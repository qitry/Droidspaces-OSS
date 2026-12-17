use std::io::Write;
use std::sync::Once;
use std::time::{SystemTime, UNIX_EPOCH};

static INIT: Once = Once::new();
static LOG_FILE: parking_lot::Mutex<Option<std::fs::File>> = parking_lot::Mutex::new(None);
const MAX_LOG_BYTES: u64 = 512 * 1024;

#[cfg(target_os = "android")]
mod android {
    use std::ffi::CString;

    #[link(name = "log")]
    unsafe extern "C" {
        fn __android_log_write(
            prio: i32,
            tag: *const std::ffi::c_char,
            text: *const std::ffi::c_char,
        ) -> i32;
    }

    pub fn write(prio: i32, tag: &str, msg: &str) {
        let tag = CString::new(tag).unwrap_or_else(|_| CString::new("DroidTerm").unwrap());
        let msg = CString::new(msg.replace('\0', " "))
            .unwrap_or_else(|_| CString::new("").unwrap());
        unsafe {
            __android_log_write(prio, tag.as_ptr(), msg.as_ptr());
        }
    }
}

#[cfg(not(target_os = "android"))]
mod android {
    pub fn write(prio: i32, tag: &str, msg: &str) {
        let level = match prio {
            2 => "E",
            3 => "W",
            4 => "I",
            5 => "D",
            _ => "V",
        };
        eprintln!("[{level}] {tag}: {msg}");
    }
}

pub fn set_log_file(path: &str) {
    let mut guard = LOG_FILE.lock();
    if path.is_empty() {
        *guard = None;
        return;
    }
    let meta = std::fs::metadata(path);
    let should_truncate = meta.map(|m| m.len() > MAX_LOG_BYTES).unwrap_or(false);
    let result = std::fs::OpenOptions::new()
        .create(true)
        .write(true)
        .truncate(should_truncate)
        .append(!should_truncate)
        .open(path);
    match result {
        Ok(mut file) => {
            let _ = writeln!(file, "--- terminal log started ---");
            *guard = Some(file);
        }
        Err(e) => {
            *guard = None;
            android::write(6, "DroidTerm", &format!("open log file failed: {e}"));
        }
    }
}

fn level_name(prio: i32) -> &'static str {
    match prio {
        6 => "E",
        5 => "W",
        4 => "I",
        3 => "D",
        _ => "V",
    }
}

pub fn log_raw(prio: i32, tag: &str, msg: &str) {
    android::write(prio, tag, msg);
    let mut guard = LOG_FILE.lock();
    if let Some(file) = guard.as_mut() {
        let secs = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_secs_f64())
            .unwrap_or(0.0);
        let _ = writeln!(file, "{secs:.3} {} {tag}: {msg}", level_name(prio));
        let _ = file.flush();
    }
}

struct Logger;

impl log::Log for Logger {
    fn enabled(&self, metadata: &log::Metadata) -> bool {
        metadata.level() <= log::Level::Info
    }

    fn log(&self, record: &log::Record) {
        if !self.enabled(record.metadata()) {
            return;
        }
        let prio = match record.level() {
            log::Level::Error => 6,
            log::Level::Warn => 5,
            log::Level::Info => 4,
            log::Level::Debug => 3,
            log::Level::Trace => 2,
        };
        log_raw(prio, "DroidTerm", &format!("{}: {}", record.target(), record.args()));
    }

    fn flush(&self) {}
}

static LOGGER: Logger = Logger;

pub fn init() {
    INIT.call_once(|| {
        let _ = log::set_logger(&LOGGER);
        log::set_max_level(log::LevelFilter::Info);
    });
}

pub fn info(msg: &str) {
    log_raw(4, "DroidTerm", msg);
}

pub fn warn(msg: &str) {
    log_raw(5, "DroidTerm", msg);
}

pub fn error(msg: &str) {
    log_raw(6, "DroidTerm", msg);
}
