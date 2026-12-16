use std::ffi::CString;
use std::io;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use parking_lot::Mutex;

pub struct Pty {
    master: libc::c_int,
    pid: libc::pid_t,
    stop: Arc<AtomicBool>,
    write_lock: Mutex<()>,
    reader: Mutex<Option<JoinHandle<()>>>,
    waiter: Mutex<Option<JoinHandle<()>>>,
}

fn set_nonblocking(fd: libc::c_int, yes: bool) {
    unsafe {
        let flags = libc::fcntl(fd, libc::F_GETFL);
        if flags >= 0 {
            let new_flags = if yes {
                flags | libc::O_NONBLOCK
            } else {
                flags & !libc::O_NONBLOCK
            };
            libc::fcntl(fd, libc::F_SETFL, new_flags);
        }
    }
}

impl Pty {
    pub fn spawn<D, E>(
        shell: &str,
        cwd: &str,
        args: &[String],
        env: &[String],
        cols: u16,
        rows: u16,
        pixel_w: u16,
        pixel_h: u16,
        on_data: D,
        on_exit: E,
    ) -> io::Result<Arc<Pty>>
    where
        D: Fn(Vec<u8>) + Send + 'static,
        E: Fn(i32) + Send + 'static,
    {
        let shell_c = CString::new(shell.as_bytes())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "shell contains NUL"))?;
        let cwd_c = CString::new(cwd.as_bytes())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "cwd contains NUL"))?;

        let mut argv_c: Vec<CString> = Vec::with_capacity(args.len());
        if args.is_empty() {
            argv_c.push(shell_c.clone());
        } else {
            for a in args {
                argv_c.push(
                    CString::new(a.as_bytes())
                        .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "arg contains NUL"))?,
                );
            }
        }
        let mut envp_c: Vec<CString> = Vec::with_capacity(env.len());
        for e in env {
            envp_c.push(
                CString::new(e.as_bytes())
                    .map_err(|_| io::Error::new(io::ErrorKind::InvalidInput, "env contains NUL"))?,
            );
        }
        let mut argv_ptrs: Vec<*const libc::c_char> = argv_c.iter().map(|s| s.as_ptr()).collect();
        argv_ptrs.push(std::ptr::null());
        let mut envp_ptrs: Vec<*const libc::c_char> = envp_c.iter().map(|s| s.as_ptr()).collect();
        envp_ptrs.push(std::ptr::null());

        let master = unsafe { libc::open(c"/dev/ptmx".as_ptr(), libc::O_RDWR | libc::O_NOCTTY | libc::O_CLOEXEC) };
        if master < 0 {
            return Err(io::Error::last_os_error());
        }

        if unsafe { libc::grantpt(master) } != 0 || unsafe { libc::unlockpt(master) } != 0 {
            let err = io::Error::last_os_error();
            unsafe { libc::close(master) };
            return Err(err);
        }

        let mut slave_name = [0 as libc::c_char; 128];
        if unsafe { libc::ptsname_r(master, slave_name.as_mut_ptr(), slave_name.len()) } != 0 {
            let err = io::Error::last_os_error();
            unsafe { libc::close(master) };
            return Err(err);
        }

        unsafe {
            let mut termios: libc::termios = std::mem::zeroed();
            if libc::tcgetattr(master, &mut termios) == 0 {
                termios.c_iflag |= libc::IUTF8;
                termios.c_iflag &= !(libc::IXON | libc::IXOFF);
                libc::tcsetattr(master, libc::TCSANOW, &termios);
            }
            let ws = libc::winsize {
                ws_row: rows,
                ws_col: cols,
                ws_xpixel: pixel_w,
                ws_ypixel: pixel_h,
            };
            libc::ioctl(master, libc::TIOCSWINSZ, &ws);
        }

        let pid = unsafe { libc::fork() };
        if pid < 0 {
            let err = io::Error::last_os_error();
            unsafe { libc::close(master) };
            return Err(err);
        }

        if pid == 0 {
            unsafe {
                // Child: reset signals, create a new session and attach the pty as controlling tty.
                let mut set: libc::sigset_t = std::mem::zeroed();
                libc::sigemptyset(&mut set);
                libc::sigprocmask(libc::SIG_SETMASK, &set, std::ptr::null_mut());
                for sig in 1..=31 {
                    if sig == libc::SIGKILL || sig == libc::SIGSTOP {
                        continue;
                    }
                    libc::signal(sig, libc::SIG_DFL);
                }

                libc::close(master);
                libc::setsid();
                let slave = libc::open(slave_name.as_ptr(), libc::O_RDWR);
                if slave < 0 {
                    libc::_exit(127);
                }
                libc::ioctl(slave, libc::TIOCSCTTY, 0);
                libc::dup2(slave, 0);
                libc::dup2(slave, 1);
                libc::dup2(slave, 2);
                if slave > 2 {
                    libc::close(slave);
                }

                let mut lim: libc::rlimit = std::mem::zeroed();
                let max_fd = if libc::getrlimit(libc::RLIMIT_NOFILE, &mut lim) == 0 {
                    lim.rlim_cur.min(65536) as libc::c_int
                } else {
                    4096
                };
                for fd in 3..max_fd {
                    libc::close(fd);
                }

                if libc::chdir(cwd_c.as_ptr()) != 0 {
                    // Keep going; the shell reports the directory error itself.
                }
                libc::execve(
                    shell_c.as_ptr(),
                    argv_ptrs.as_ptr(),
                    envp_ptrs.as_ptr(),
                );
                libc::_exit(127);
            }
        }

        // Parent.
        set_nonblocking(master, true);

        let stop = Arc::new(AtomicBool::new(false));
        let pty = Arc::new(Pty {
            master,
            pid,
            stop: stop.clone(),
            write_lock: Mutex::new(()),
            reader: Mutex::new(None),
            waiter: Mutex::new(None),
        });

        let reader_stop = stop.clone();
        let reader_fd = master;
        let reader = std::thread::Builder::new()
            .name("ds-pty-read".into())
            .spawn(move || {
                let mut buf = [0u8; 32768];
                loop {
                    if reader_stop.load(Ordering::Relaxed) {
                        break;
                    }
                    let mut pfd = libc::pollfd {
                        fd: reader_fd,
                        events: libc::POLLIN,
                        revents: 0,
                    };
                    let rc = unsafe { libc::poll(&mut pfd, 1, 200) };
                    if rc < 0 {
                        let err = io::Error::last_os_error();
                        if err.kind() == io::ErrorKind::Interrupted {
                            continue;
                        }
                        break;
                    }
                    if rc == 0 {
                        continue;
                    }
                    if pfd.revents & (libc::POLLIN | libc::POLLHUP) != 0 {
                        let n = unsafe { libc::read(reader_fd, buf.as_mut_ptr().cast(), buf.len()) };
                        if n > 0 {
                            on_data(buf[..n as usize].to_vec());
                        } else if n == 0 {
                            break;
                        } else {
                            let err = io::Error::last_os_error();
                            if err.kind() == io::ErrorKind::WouldBlock
                                || err.kind() == io::ErrorKind::Interrupted
                            {
                                continue;
                            }
                            // EIO means the slave side closed.
                            break;
                        }
                    } else if pfd.revents & (libc::POLLERR | libc::POLLNVAL) != 0 {
                        break;
                    }
                }
            })?;
        *pty.reader.lock() = Some(reader);

        let waiter_pid = pid;
        let waiter = std::thread::Builder::new()
            .name("ds-pty-wait".into())
            .spawn(move || {
                let mut status: libc::c_int = 0;
                loop {
                    let rc = unsafe { libc::waitpid(waiter_pid, &mut status, 0) };
                    if rc < 0 {
                        let err = io::Error::last_os_error();
                        if err.kind() == io::ErrorKind::Interrupted {
                            continue;
                        }
                        on_exit(0);
                        return;
                    }
                    if rc == waiter_pid {
                        let code = if libc::WIFEXITED(status) {
                            libc::WEXITSTATUS(status)
                        } else if libc::WIFSIGNALED(status) {
                            -libc::WTERMSIG(status)
                        } else {
                            0
                        };
                        on_exit(code);
                        return;
                    }
                }
            })?;
        *pty.waiter.lock() = Some(waiter);

        Ok(pty)
    }

    pub fn write(&self, data: &[u8]) {
        if data.is_empty() {
            return;
        }
        let _guard = self.write_lock.lock();
        let mut off = 0usize;
        let deadline = Instant::now() + Duration::from_secs(5);
        while off < data.len() {
            if self.stop.load(Ordering::Relaxed) {
                return;
            }
            if Instant::now() > deadline {
                return;
            }
            let n = unsafe {
                libc::write(
                    self.master,
                    data[off..].as_ptr().cast(),
                    data.len() - off,
                )
            };
            if n > 0 {
                off += n as usize;
                continue;
            }
            let err = io::Error::last_os_error();
            if err.kind() == io::ErrorKind::Interrupted {
                continue;
            }
            if err.kind() == io::ErrorKind::WouldBlock {
                let mut pfd = libc::pollfd {
                    fd: self.master,
                    events: libc::POLLOUT,
                    revents: 0,
                };
                unsafe { libc::poll(&mut pfd, 1, 100) };
                continue;
            }
            return;
        }
    }

    pub fn resize(&self, cols: u16, rows: u16, pixel_w: u16, pixel_h: u16) {
        let ws = libc::winsize {
            ws_row: rows,
            ws_col: cols,
            ws_xpixel: pixel_w,
            ws_ypixel: pixel_h,
        };
        unsafe {
            libc::ioctl(self.master, libc::TIOCSWINSZ, &ws);
        }
    }

    pub fn kill(&self, sig: libc::c_int) {
        unsafe {
            // The child called setsid(), so its pid is also its process group id.
            libc::kill(-self.pid, sig);
            libc::kill(self.pid, sig);
        }
    }

    pub fn is_running(&self) -> bool {
        let mut status: libc::c_int = 0;
        let rc = unsafe { libc::waitpid(self.pid, &mut status, libc::WNOHANG) };
        rc == 0
    }
}

impl Drop for Pty {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Relaxed);
        self.kill(libc::SIGHUP);
        self.kill(libc::SIGKILL);
        if let Some(h) = self.waiter.lock().take() {
            let _ = h.join();
        }
        if let Some(h) = self.reader.lock().take() {
            let _ = h.join();
        }
        unsafe {
            libc::close(self.master);
        }
    }
}
