use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicI32, AtomicU16, AtomicU32, AtomicU64, Ordering};
use std::time::Duration;

use flume::{Receiver, Sender};
use libghostty_vt::color::{Palette, PaletteIndex, Rgb};
use libghostty_vt::effect::{
    ClipboardMime, ClipboardWrite, OnBell, OnClipboardWrite, OnColorScheme, OnPtyWrite,
    OnRenderHold, OnSize, OnTitleChanged, Replied,
};
use libghostty_vt::focus;
use libghostty_vt::fmt::{Format, Formatter};
use libghostty_vt::key;
use libghostty_vt::mode::Mode;
use libghostty_vt::mouse;
use libghostty_vt::paste::{self, Source};
use libghostty_vt::point::{Coordinate, Point, Space};
use libghostty_vt::render::{CellIterator, RowIterator};
use libghostty_vt::report::{ColorScheme, SizeReportSize};
use libghostty_vt::screen::{CellWide, Screen};
use libghostty_vt::style::{StyleColor, Underline};
use libghostty_vt::terminal::{CursorStyle, ScrollViewport};
use libghostty_vt::{RenderState, Terminal};

use crate::frame::{CellData, CursorData, Frame, FLAG_BOLD, FLAG_FAINT, FLAG_ITALIC, FLAG_OVERLINE, FLAG_STRIKE};
use crate::keymap;
use crate::pty::Pty;

pub const EV_TEXT: u32 = 1 << 0;
pub const EV_TITLE: u32 = 1 << 1;
pub const EV_CLIPBOARD: u32 = 1 << 2;
pub const EV_BELL: u32 = 1 << 3;
pub const EV_FINISHED: u32 = 1 << 4;

pub enum VtCommand {
    Write(Vec<u8>),
    WritePty(Vec<u8>),
    Paste(String),
    Key {
        key_code: i32,
        action: i32,
        mods: u16,
        text: Option<String>,
        unshifted: Option<char>,
    },
    Mouse {
        action: i32,
        button: i32,
        mods: u16,
        x: f32,
        y: f32,
        screen_w: u32,
        screen_h: u32,
        cell_w: u32,
        cell_h: u32,
    },
    Focus(bool),
    Resize {
        cols: u16,
        rows: u16,
        cell_w: u32,
        cell_h: u32,
    },
    Scroll(isize),
    SelectStart {
        x: u16,
        y: u16,
        kind: i32,
    },
    SelectUpdate {
        x: u16,
        y: u16,
    },
    SelectClear,
    SelectAll,
    CopySelection(Sender<Option<String>>),
    SetTheme {
        dark: bool,
        fg: u32,
        bg: u32,
        cursor: u32,
    },
    Kill,
    Exited(i32),
    Terminate,
}

pub struct Wake {
    seq: AtomicU64,
    mutex: parking_lot::Mutex<()>,
    cv: parking_lot::Condvar,
}

impl Wake {
    pub fn new() -> Self {
        Self {
            seq: AtomicU64::new(0),
            mutex: parking_lot::Mutex::new(()),
            cv: parking_lot::Condvar::new(),
        }
    }

    pub fn notify(&self) {
        self.seq.fetch_add(1, Ordering::SeqCst);
        let _g = self.mutex.lock();
        self.cv.notify_all();
    }

    pub fn seq(&self) -> u64 {
        self.seq.load(Ordering::SeqCst)
    }

    pub fn wait_since(&self, seen: u64, dur: Duration) {
        let mut g = self.mutex.lock();
        if self.seq.load(Ordering::SeqCst) == seen {
            self.cv.wait_for(&mut g, dur);
        }
    }
}

pub struct Shared {
    pub frame: parking_lot::Mutex<Option<Arc<Frame>>>,
    pub frame_gen: AtomicU64,
    pub wake: Wake,
    pub events: AtomicU32,
    pub title: parking_lot::Mutex<String>,
    pub clipboard: parking_lot::Mutex<Option<String>>,
    pub running: AtomicBool,
    pub finished: AtomicBool,
    pub exit_code: AtomicI32,
    pub mouse_tracking: AtomicBool,
    pub alt_screen: AtomicBool,
    pub cursor_blinking: AtomicBool,
    pub dark: AtomicBool,
    pub font_size_bits: AtomicU32,
    pub cell_w: AtomicU32,
    pub cell_h: AtomicU32,
}

impl Shared {
    pub fn new() -> Self {
        Self {
            frame: parking_lot::Mutex::new(None),
            frame_gen: AtomicU64::new(0),
            wake: Wake::new(),
            events: AtomicU32::new(0),
            title: parking_lot::Mutex::new(String::new()),
            clipboard: parking_lot::Mutex::new(None),
            running: AtomicBool::new(true),
            finished: AtomicBool::new(false),
            exit_code: AtomicI32::new(0),
            mouse_tracking: AtomicBool::new(false),
            alt_screen: AtomicBool::new(false),
            cursor_blinking: AtomicBool::new(true),
            dark: AtomicBool::new(true),
            font_size_bits: AtomicU32::new(16.0f32.to_bits()),
            cell_w: AtomicU32::new(8),
            cell_h: AtomicU32::new(16),
        }
    }

    pub fn raise(&self, bits: u32) {
        self.events.fetch_or(bits, Ordering::SeqCst);
        self.wake.notify();
    }

    pub fn take_events(&self) -> u32 {
        self.events.swap(0, Ordering::SeqCst)
    }

    pub fn wait_events(&self, timeout_ms: u64) -> u32 {
        let deadline = std::time::Instant::now() + Duration::from_millis(timeout_ms);
        loop {
            let seen = self.wake.seq();
            let ev = self.take_events();
            if ev != 0 {
                return ev;
            }
            let now = std::time::Instant::now();
            if now >= deadline {
                return 0;
            }
            self.wake.wait_since(seen, (deadline - now).min(Duration::from_millis(200)));
        }
    }

    pub fn wait_frame(&self, last_gen: u64, timeout_ms: u64) -> u64 {
        let deadline = std::time::Instant::now() + Duration::from_millis(timeout_ms);
        loop {
            let seen = self.wake.seq();
            let generation = self.frame_gen.load(Ordering::SeqCst);
            if generation != last_gen {
                return generation;
            }
            let now = std::time::Instant::now();
            if now >= deadline {
                return generation;
            }
            self.wake.wait_since(seen, (deadline - now).min(Duration::from_millis(200)));
        }
    }
}

struct SizeInfo {
    cols: AtomicU16,
    rows: AtomicU16,
    cell_w: AtomicU32,
    cell_h: AtomicU32,
}

struct Effects {
    shared: Arc<Shared>,
    pty: Arc<Pty>,
    size: Arc<SizeInfo>,
}

impl OnPtyWrite for Effects {
    fn on_pty_write(&mut self, _terminal: &Terminal<'_>, data: &[u8]) {
        self.pty.write(data);
    }
}

impl OnBell for Effects {
    fn on_bell(&mut self, _terminal: &Terminal<'_>) {
        self.shared.raise(EV_BELL);
    }
}

impl OnTitleChanged for Effects {
    fn on_title_changed(&mut self, terminal: &Terminal<'_>) {
        if let Ok(title) = terminal.title() {
            let s = String::from_utf8_lossy(title).into_owned();
            *self.shared.title.lock() = s;
            self.shared.raise(EV_TITLE);
        }
    }
}

impl OnSize for Effects {
    fn on_size(&mut self, _terminal: &Terminal<'_>) -> Option<SizeReportSize> {
        Some(SizeReportSize {
            rows: self.size.rows.load(Ordering::Relaxed),
            columns: self.size.cols.load(Ordering::Relaxed),
            cell_width: self.size.cell_w.load(Ordering::Relaxed),
            cell_height: self.size.cell_h.load(Ordering::Relaxed),
        })
    }
}

impl OnColorScheme for Effects {
    fn on_color_scheme(&mut self, _terminal: &Terminal<'_>) -> Option<ColorScheme> {
        Some(if self.shared.dark.load(Ordering::Relaxed) {
            ColorScheme::Dark
        } else {
            ColorScheme::Light
        })
    }
}

impl OnClipboardWrite for Effects {
    fn on_clipboard_write<'t>(
        &mut self,
        _terminal: &'t Terminal<'_>,
        write: ClipboardWrite<'t>,
    ) -> Replied {
        let mut chosen: Option<String> = None;
        let mut fallback: Option<String> = None;
        for content in write.contents() {
            let text = String::from_utf8_lossy(content.data).into_owned();
            if content.mime.starts_with(b"text/") && chosen.is_none() {
                chosen = Some(text.clone());
            }
            if fallback.is_none() {
                fallback = Some(text);
            }
        }
        if let Some(text) = chosen.or(fallback) {
            *self.shared.clipboard.lock() = Some(text);
            self.shared.raise(EV_CLIPBOARD);
        }
        write.reply(Ok(())).finish()
    }
}

impl OnRenderHold for Effects {
    fn on_render_hold(&mut self, _terminal: &Terminal<'_>, _held: bool) {}
}

pub struct Session {
    pub shared: Arc<Shared>,
    tx: Sender<VtCommand>,
    join: parking_lot::Mutex<Option<std::thread::JoinHandle<()>>>,
}

impl Session {
    pub fn send(&self, cmd: VtCommand) {
        let _ = self.tx.send(cmd);
    }

    pub fn copy_selection(&self) -> Option<String> {
        let (tx, rx) = flume::bounded(1);
        if self.tx.send(VtCommand::CopySelection(tx)).is_err() {
            return None;
        }
        rx.recv_timeout(Duration::from_millis(1000)).ok().flatten()
    }

    pub fn kill(&self) {
        self.send(VtCommand::Kill);
    }

    pub fn destroy(&self) {
        let _ = self.tx.send(VtCommand::Terminate);
        if let Some(h) = self.join.lock().take() {
            let _ = h.join();
        }
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        let _ = self.tx.send(VtCommand::Terminate);
        if let Some(h) = self.join.lock().take() {
            let _ = h.join();
        }
    }
}

pub struct SpawnParams {
    pub shell: String,
    pub cwd: String,
    pub args: Vec<String>,
    pub env: Vec<String>,
    pub cols: u16,
    pub rows: u16,
    pub cell_w: u32,
    pub cell_h: u32,
    pub dark: bool,
    pub fg: u32,
    pub bg: u32,
    pub cursor: u32,
}

fn rgb_from_argb(argb: u32) -> Rgb {
    Rgb {
        r: ((argb >> 16) & 0xff) as u8,
        g: ((argb >> 8) & 0xff) as u8,
        b: (argb & 0xff) as u8,
    }
}

fn termux_palette() -> Palette {
    let mut p = Palette::default();
    const ANSI16: [u32; 16] = [
        0x000000, 0xcd0000, 0x00cd00, 0xcdcd00, 0x6495ed, 0xcd00cd, 0x00cdcd, 0xe5e5e5,
        0x7f7f7f, 0xff0000, 0x00ff00, 0xffff00, 0x5c5cff, 0xff00ff, 0x00ffff, 0xffffff,
    ];
    for (i, c) in ANSI16.iter().enumerate() {
        p.0[i] = rgb_from_argb(*c);
    }
    let levels = [0u8, 95, 135, 175, 215, 255];
    for r in 0..6u8 {
        for g in 0..6u8 {
            for b in 0..6u8 {
                let idx = 16 + (r as usize) * 36 + (g as usize) * 6 + (b as usize);
                p.0[idx] = Rgb {
                    r: levels[r as usize],
                    g: levels[g as usize],
                    b: levels[b as usize],
                };
            }
        }
    }
    for i in 0..24u8 {
        let v = 8 + 10 * i;
        p.0[232 + i as usize] = Rgb { r: v, g: v, b: v };
    }
    p
}

pub fn spawn(params: SpawnParams) -> Result<Arc<Session>, String> {
    let (tx, rx) = flume::unbounded::<VtCommand>();
    let tx_data = tx.clone();
    let tx_exit = tx.clone();
    let pty = Pty::spawn(
        &params.shell,
        &params.cwd,
        &params.args,
        &params.env,
        params.cols,
        params.rows,
        (params.cols as u32 * params.cell_w).min(u16::MAX as u32) as u16,
        (params.rows as u32 * params.cell_h).min(u16::MAX as u32) as u16,
        move |data| {
            let _ = tx_data.send(VtCommand::Write(data));
        },
        move |code| {
            let _ = tx_exit.send(VtCommand::Exited(code));
        },
    )
    .map_err(|e| format!("pty spawn failed: {e}"))?;

    let shared = Arc::new(Shared::new());
    shared.dark.store(params.dark, Ordering::Relaxed);
    shared.cell_w.store(params.cell_w.max(1), Ordering::Relaxed);
    shared.cell_h.store(params.cell_h.max(1), Ordering::Relaxed);

    let size = Arc::new(SizeInfo {
        cols: AtomicU16::new(params.cols),
        rows: AtomicU16::new(params.rows),
        cell_w: AtomicU32::new(params.cell_w),
        cell_h: AtomicU32::new(params.cell_h),
    });

    let effects = Effects {
        shared: shared.clone(),
        pty: pty.clone(),
        size: size.clone(),
    };

    let shared_thread = shared.clone();
    let pty_thread = pty.clone();
    let join = std::thread::Builder::new()
        .name("ds-vt".into())
        .spawn(move || {
            run_vt_thread(rx, shared_thread, pty_thread, size, effects, params);
        })
        .map_err(|e| format!("vt thread spawn failed: {e}"))?;

    Ok(Arc::new(Session {
        shared,
        tx,
        join: parking_lot::Mutex::new(Some(join)),
    }))
}

struct VtState {
    terminal: Terminal<'static>,
    render_state: RenderState<'static>,
    rows: RowIterator<'static>,
    cells: CellIterator<'static>,
    key_encoder: key::Encoder<'static>,
    mouse_encoder: mouse::Encoder<'static>,
    selection_anchor: Option<libghostty_vt::grid_ref::TrackedGridRef<'static>>,
    selection_end: Option<libghostty_vt::grid_ref::TrackedGridRef<'static>>,
    frame: Frame,
    logged_content: bool,
}

fn run_vt_thread(
    rx: Receiver<VtCommand>,
    shared: Arc<Shared>,
    pty: Arc<Pty>,
    size: Arc<SizeInfo>,
    effects: Effects,
    params: SpawnParams,
) {
    let mut terminal: Terminal<'static> = match Terminal::new(params.cols, params.rows) {
        Ok(t) => t,
        Err(e) => {
            crate::log::error(&format!("terminal create failed: {e}"));
            shared.running.store(false, Ordering::SeqCst);
            shared.finished.store(true, Ordering::SeqCst);
            shared.raise(EV_FINISHED);
            return;
        }
    };

    let _ = terminal.set_scrollback_max_lines(Some(2000));
    let _ = terminal.set_terminfo_name(b"xterm-256color");
    let _ = terminal.set_default_cursor_style(Some(CursorStyle::Block));
    let _ = terminal.set_default_cursor_blink(Some(true));
    let _ = terminal.set_default_color_palette(Some(termux_palette()));
    let _ = terminal.set_default_fg_color(Some(rgb_from_argb(params.fg)));
    let _ = terminal.set_default_bg_color(Some(rgb_from_argb(params.bg)));
    let _ = terminal.set_default_cursor_color(Some(rgb_from_argb(params.cursor)));
    let _ = terminal.resize(params.cols, params.rows, params.cell_w, params.cell_h);

    if let Ok(effects) = terminal.register_effects(effects) {
        let _ = effects
            .with_on_pty_write()
            .and_then(|e| e.with_on_bell())
            .and_then(|e| e.with_on_title_changed())
            .and_then(|e| e.with_on_size())
            .and_then(|e| e.with_on_color_scheme())
            .and_then(|e| e.with_on_clipboard_write())
            .and_then(|e| e.with_on_render_hold());
    }

    let mut state = VtState {
        terminal,
        render_state: match RenderState::new() {
            Ok(r) => r,
            Err(_) => return,
        },
        rows: match RowIterator::new() {
            Ok(r) => r,
            Err(_) => return,
        },
        cells: match CellIterator::new() {
            Ok(c) => c,
            Err(_) => return,
        },
        key_encoder: match key::Encoder::new() {
            Ok(e) => e,
            Err(_) => return,
        },
        mouse_encoder: match mouse::Encoder::new() {
            Ok(e) => e,
            Err(_) => return,
        },
        selection_anchor: None,
        selection_end: None,
        frame: Frame {
            cols: params.cols,
            rows: params.rows,
            default_bg: [0, 0, 0],
            default_fg: [255, 255, 255],
            cursor: None,
            cells: Vec::new(),
            clusters: String::new(),
            mouse_tracking: false,
            alt_screen: false,
        },
        logged_content: false,
    };

    let mut dirty = true;
    let mut batch: Vec<VtCommand> = Vec::with_capacity(32);

    loop {
        match rx.recv_timeout(Duration::from_millis(500)) {
            Ok(cmd) => batch.push(cmd),
            Err(flume::RecvTimeoutError::Timeout) => {
                if dirty {
                    publish_frame(&mut state, &shared);
                    dirty = false;
                }
                continue;
            }
            Err(flume::RecvTimeoutError::Disconnected) => break,
        }
        while let Ok(cmd) = rx.try_recv() {
            batch.push(cmd);
            if batch.len() >= 512 {
                break;
            }
        }

        let mut terminate = false;
        for cmd in batch.drain(..) {
            match cmd {
                VtCommand::Write(data) => {
                    if !shared.finished.load(Ordering::Relaxed) {
                        state.terminal.vt_write(&data);
                        dirty = true;
                    }
                }
                VtCommand::WritePty(data) => {
                    if !shared.finished.load(Ordering::Relaxed) {
                        pty.write(&data);
                    }
                }
                VtCommand::Paste(text) => {
                    if !shared.finished.load(Ordering::Relaxed) {
                        let mimes = [ClipboardMime::new(b"text/plain")];
                        let _ = state.terminal.paste(
                            paste::Options::new()
                                .with_source(Source::Clipboard)
                                .with_allow_unsafe(true),
                            &mimes,
                            |_mime, w| w.write_all(text.as_bytes()),
                        );
                    }
                }
                VtCommand::Key {
                    key_code,
                    action,
                    mods,
                    text,
                    unshifted,
                } => {
                    if shared.finished.load(Ordering::Relaxed) {
                        continue;
                    }
                    state.key_encoder.set_options_from_terminal(&state.terminal);
                    let k = keymap::map_android_keycode(key_code);
                    let act = match action {
                        1 => key::Action::Release,
                        2 => key::Action::Repeat,
                        _ => key::Action::Press,
                    };
                    let m = key::Mods::from_bits_truncate(mods);
                    if let Ok(mut ev) = key::Event::new() {
                        ev.set_action(act)
                            .set_key(k)
                            .set_mods(m)
                            .set_utf8(text)
                            .set_unshifted_codepoint(unshifted.unwrap_or('\0'));
                        let mut buf = Vec::with_capacity(64);
                        if state.key_encoder.encode_to_vec(&ev, &mut buf).is_ok() && !buf.is_empty() {
                            pty.write(&buf);
                        }
                    }
                }
                VtCommand::Mouse {
                    action,
                    button,
                    mods,
                    x,
                    y,
                    screen_w,
                    screen_h,
                    cell_w,
                    cell_h,
                } => {
                    if shared.finished.load(Ordering::Relaxed) {
                        continue;
                    }
                    state.mouse_encoder.set_options_from_terminal(&state.terminal);
                    let _ = state.mouse_encoder.set_size(mouse::EncoderSize {
                        screen_width: screen_w,
                        screen_height: screen_h,
                        cell_width: cell_w.max(1),
                        cell_height: cell_h.max(1),
                        padding_top: 0,
                        padding_bottom: 0,
                        padding_right: 0,
                        padding_left: 0,
                    });
                    state.mouse_encoder.set_track_last_cell(true);
                    state
                        .mouse_encoder
                        .set_any_button_pressed(button >= 0 && action != 1);
                    let act = match action {
                        1 => mouse::Action::Release,
                        2 => mouse::Action::Motion,
                        _ => mouse::Action::Press,
                    };
                    let btn = match button {
                        0 => Some(mouse::Button::Left),
                        1 => Some(mouse::Button::Middle),
                        2 => Some(mouse::Button::Right),
                        3 => Some(mouse::Button::Four),
                        4 => Some(mouse::Button::Five),
                        5 => Some(mouse::Button::Six),
                        6 => Some(mouse::Button::Seven),
                        7 => Some(mouse::Button::Eight),
                        _ => None,
                    };
                    if let Ok(mut ev) = mouse::Event::new() {
                        ev.set_action(act)
                            .set_button(btn)
                            .set_mods(key::Mods::from_bits_truncate(mods))
                            .set_position(mouse::Position { x, y });
                        let mut buf = Vec::with_capacity(64);
                        if state.mouse_encoder.encode_to_vec(&ev, &mut buf).is_ok() && !buf.is_empty() {
                            pty.write(&buf);
                        }
                    }
                }
                VtCommand::Focus(focused) => {
                    if shared.finished.load(Ordering::Relaxed) {
                        continue;
                    }
                    if state.terminal.mode(Mode::FOCUS_EVENT).unwrap_or(false) {
                        let ev = if focused {
                            focus::Event::Gained
                        } else {
                            focus::Event::Lost
                        };
                        let mut buf = [0u8; 8];
                        if let Ok(n) = ev.encode(&mut buf) {
                            pty.write(&buf[..n]);
                        }
                    }
                }
                VtCommand::Resize {
                    cols,
                    rows,
                    cell_w,
                    cell_h,
                } => {
                    let cols = cols.max(1);
                    let rows = rows.max(1);
                    let cell_w = cell_w.max(1);
                    let cell_h = cell_h.max(1);
                    size.cols.store(cols, Ordering::Relaxed);
                    size.rows.store(rows, Ordering::Relaxed);
                    size.cell_w.store(cell_w, Ordering::Relaxed);
                    size.cell_h.store(cell_h, Ordering::Relaxed);
                    let _ = state.terminal.resize(cols, rows, cell_w, cell_h);
                    pty.resize(
                        cols,
                        rows,
                        (cols as u32 * cell_w).min(u16::MAX as u32) as u16,
                        (rows as u32 * cell_h).min(u16::MAX as u32) as u16,
                    );
                    dirty = true;
                }
                VtCommand::Scroll(delta) => {
                    if delta != 0 {
                        let _ = state.terminal.scroll_viewport(ScrollViewport::Delta(-delta));
                        dirty = true;
                    }
                }
                VtCommand::SelectStart { x, y, kind } => {
                    handle_select_start(&mut state, x, y, kind);
                    dirty = true;
                }
                VtCommand::SelectUpdate { x, y } => {
                    handle_select_update(&mut state, x, y);
                    dirty = true;
                }
                VtCommand::SelectClear => {
                    let _ = state.terminal.set_selection(None);
                    state.selection_anchor = None;
                    state.selection_end = None;
                    dirty = true;
                }
                VtCommand::SelectAll => {
                    if let Ok(Some(sel)) = state.terminal.select_all() {
                        let _ = state.terminal.set_selection(Some(sel));
                        dirty = true;
                    }
                }
                VtCommand::CopySelection(reply) => {
                    let text = extract_selection(&state.terminal);
                    let _ = reply.send(text);
                }
                VtCommand::SetTheme {
                    dark,
                    fg,
                    bg,
                    cursor,
                } => {
                    shared.dark.store(dark, Ordering::Relaxed);
                    let _ = state.terminal.set_default_fg_color(Some(rgb_from_argb(fg)));
                    let _ = state.terminal.set_default_bg_color(Some(rgb_from_argb(bg)));
                    let _ = state.terminal.set_default_cursor_color(Some(rgb_from_argb(cursor)));
                    dirty = true;
                }
                VtCommand::Kill => {
                    pty.kill(libc::SIGHUP);
                    pty.kill(libc::SIGKILL);
                }
                VtCommand::Exited(code) => {
                    if shared.finished.swap(true, Ordering::SeqCst) {
                        continue;
                    }
                    shared.running.store(false, Ordering::SeqCst);
                    shared.exit_code.store(code, Ordering::SeqCst);
                    let suffix = if code > 0 {
                        format!(" (code {code})")
                    } else if code < 0 {
                        format!(" (signal {})", -code)
                    } else {
                        String::new()
                    };
                    let msg = format!("\r\n[Process completed{suffix} - press Enter]");
                    state.terminal.vt_write(msg.as_bytes());
                    shared.raise(EV_FINISHED | EV_TEXT);
                    dirty = true;
                }
                VtCommand::Terminate => {
                    terminate = true;
                }
            }
        }

        if dirty || terminate {
            publish_frame(&mut state, &shared);
            dirty = false;
        }
        if terminate {
            pty.kill(libc::SIGHUP);
            pty.kill(libc::SIGKILL);
            break;
        }
    }

    shared.running.store(false, Ordering::SeqCst);
}

fn handle_select_start(state: &mut VtState, x: u16, y: u16, kind: i32) {
    let coord = Coordinate { x, y: y as u32 };
    let point = Point::Viewport(coord);
    state.selection_anchor = state.terminal.track_grid_ref(point).ok();
    state.selection_end = None;

    let cols = state.terminal.cols().unwrap_or(1);
    let rows = state.terminal.rows().unwrap_or(1);
    let x = x.min(cols.saturating_sub(1));
    let y = y.min(rows.saturating_sub(1));
    let point = Point::Viewport(Coordinate { x, y: y as u32 });

    if kind == 1 {
        // word selection
        if let Ok(grid_ref) = state.terminal.grid_ref(point) {
            if let Ok(Some(sel)) = state.terminal.select_word(grid_ref).finish() {
                if let (Ok(Some(c1)), Ok(Some(c2))) = (
                    state.terminal.point_from_grid_ref(sel.start(), Space::Viewport),
                    state.terminal.point_from_grid_ref(sel.end(), Space::Viewport),
                ) {
                    state.selection_anchor = state.terminal.track_grid_ref(Point::Viewport(c1)).ok();
                    state.selection_end = state.terminal.track_grid_ref(Point::Viewport(c2)).ok();
                }
                let _ = state.terminal.set_selection(Some(sel));
            }
        }
    } else if kind == 2 {
        // line selection
        if let Ok(grid_ref) = state.terminal.grid_ref(point) {
            if let Ok(Some(sel)) = state.terminal.select_line(grid_ref).finish() {
                if let (Ok(Some(c1)), Ok(Some(c2))) = (
                    state.terminal.point_from_grid_ref(sel.start(), Space::Viewport),
                    state.terminal.point_from_grid_ref(sel.end(), Space::Viewport),
                ) {
                    state.selection_anchor = state.terminal.track_grid_ref(Point::Viewport(c1)).ok();
                    state.selection_end = state.terminal.track_grid_ref(Point::Viewport(c2)).ok();
                }
                let _ = state.terminal.set_selection(Some(sel));
            }
        }
    }
}

fn handle_select_update(state: &mut VtState, x: u16, y: u16) {
    let cols = state.terminal.cols().unwrap_or(1);
    let rows = state.terminal.rows().unwrap_or(1);
    let x = x.min(cols.saturating_sub(1));
    let y = y.min(rows.saturating_sub(1));
    let current = Point::Viewport(Coordinate { x, y: y as u32 });
    if let Ok(cur_ref) = state.terminal.grid_ref(current) {
        let start = state
            .selection_anchor
            .as_ref()
            .and_then(|t| t.snapshot(&state.terminal).ok().flatten());
        if let Some(start) = start {
            let sel = state.terminal.select(start, cur_ref, false);
            let _ = state.terminal.set_selection(Some(sel));
        }
    }
}

fn extract_selection(terminal: &Terminal<'_>) -> Option<String> {
    let sel = terminal.selection().ok().flatten()?;
    let mut formatter = Formatter::new(terminal).ok()?;
    let _ = formatter.set_format(Format::Plain);
    let _ = formatter.set_unwrap(true);
    let _ = formatter.set_trim(true);
    let _ = formatter.set_selection(Some(sel));
    let bytes = formatter.format_alloc(None).ok()?;
    Some(String::from_utf8_lossy(&bytes).into_owned())
}

fn resolve_color(c: StyleColor, palette: &[Rgb; 256], default: Rgb) -> Rgb {
    match c {
        StyleColor::None => default,
        StyleColor::Palette(PaletteIndex(i)) => palette[i as usize],
        StyleColor::Rgb(rgb) => rgb,
    }
}

fn underline_code(u: Underline) -> u16 {
    match u {
        Underline::None => 0,
        Underline::Single => 1,
        Underline::Double => 2,
        Underline::Curly => 3,
        Underline::Dotted => 4,
        Underline::Dashed => 5,
        _ => 1,
    }
}

fn publish_frame(state: &mut VtState, shared: &Shared) {
    let snapshot = match state.render_state.update(&state.terminal) {
        Ok(s) => s,
        Err(e) => {
            crate::log::error(&format!("render_state.update failed: {e}"));
            return;
        }
    };

    let cols = snapshot.cols().unwrap_or(state.frame.cols);
    let rows = snapshot.rows().unwrap_or(state.frame.rows);
    let colors = match snapshot.colors() {
        Ok(c) => c,
        Err(e) => {
            crate::log::error(&format!("snapshot.colors failed: {e}"));
            return;
        }
    };
    let default_fg = colors.foreground;
    let default_bg = colors.background;
    let palette = colors.palette;

    let frame = &mut state.frame;
    frame.cols = cols;
    frame.rows = rows;
    frame.default_bg = [default_bg.r, default_bg.g, default_bg.b];
    frame.default_fg = [default_fg.r, default_fg.g, default_fg.b];
    frame.clusters.clear();
    frame.cells.clear();
    frame.cells.reserve(cols as usize * rows as usize);

    let mut cluster_buf = String::new();

    if let Ok(mut row_iter) = state.rows.update(&snapshot) {
        while let Some(row) = row_iter.next() {
            let selection = row.selection().ok().flatten();
            let mut cell_iter = match state.cells.update(row) {
                Ok(c) => c,
                Err(_) => continue,
            };
            let mut col: u16 = 0;
            while let Some(cell) = cell_iter.next() {
                let wide = cell
                    .raw_cell()
                    .and_then(|c| c.wide())
                    .unwrap_or(CellWide::Narrow);
                let width = match wide {
                    CellWide::Wide => 2u8,
                    CellWide::Narrow => 1u8,
                    _ => 0u8,
                };

                let style = cell.style().unwrap_or_default();
                let mut fg = resolve_color(style.fg_color, &palette, default_fg);
                let mut bg = resolve_color(style.bg_color, &palette, default_bg);
                if style.bold {
                    if let StyleColor::Palette(PaletteIndex(i)) = style.fg_color {
                        if i < 8 {
                            fg = palette[(i + 8) as usize];
                        }
                    }
                }
                if style.faint {
                    fg = Rgb {
                        r: (fg.r as u16 * 2 / 3) as u8,
                        g: (fg.g as u16 * 2 / 3) as u8,
                        b: (fg.b as u16 * 2 / 3) as u8,
                    };
                }
                if style.inverse {
                    std::mem::swap(&mut fg, &mut bg);
                }
                if style.invisible {
                    fg = bg;
                }
                let selected = selection
                    .map(|s| col >= s.start_x && col <= s.end_x)
                    .unwrap_or(false);
                if selected {
                    std::mem::swap(&mut fg, &mut bg);
                }
                let mut deco = resolve_color(style.underline_color, &palette, fg);
                if style.underline != Underline::None && matches!(style.underline_color, StyleColor::None) {
                    deco = fg;
                }

                cluster_buf.clear();
                if width != 0 && cell.graphemes_utf8(&mut cluster_buf).is_ok() {
                    // keep
                }
                let cluster_off = frame.clusters.len() as u32;
                let cluster_len = cluster_buf.len().min(u16::MAX as usize) as u16;
                if cluster_len > 0 {
                    frame.clusters.push_str(&cluster_buf);
                }

                let mut flags = 0u16;
                if style.bold {
                    flags |= FLAG_BOLD;
                }
                if style.italic {
                    flags |= FLAG_ITALIC;
                }
                if style.faint {
                    flags |= FLAG_FAINT;
                }
                if style.strikethrough {
                    flags |= FLAG_STRIKE;
                }
                if style.overline {
                    flags |= FLAG_OVERLINE;
                }
                flags |= underline_code(style.underline) << 6;

                frame.cells.push(CellData {
                    cluster_off,
                    cluster_len,
                    fg: [fg.r, fg.g, fg.b],
                    bg: [bg.r, bg.g, bg.b],
                    deco: [deco.r, deco.g, deco.b],
                    flags,
                    width,
                });
                col = col.saturating_add(1);
                if col >= cols {
                    break;
                }
            }
            while (frame.cells.len() % cols.max(1) as usize) != 0 {
                frame.cells.push(CellData {
                    width: 0,
                    ..Default::default()
                });
            }
        }
    }

    // Pad missing cells.
    let total = cols as usize * rows as usize;
    while frame.cells.len() < total {
        frame.cells.push(CellData {
            width: 0,
            ..Default::default()
        });
    }
    frame.cells.truncate(total);

    let cursor = snapshot.cursor().ok();
    frame.cursor = cursor.and_then(|c| {
        let vp = c.viewport?;
        let color = snapshot
            .cursor_color()
            .ok()
            .flatten()
            .or(colors.cursor)
            .unwrap_or(default_fg);
        let style = match c.visual_style {
            CursorStyle::Block => 0u8,
            CursorStyle::Bar => 1u8,
            CursorStyle::Underline => 2u8,
            CursorStyle::BlockHollow => 3u8,
            _ => 0u8,
        };
        Some(CursorData {
            x: vp.x,
            y: vp.y,
            style,
            visible: c.visible,
            blinking: c.blinking,
            color: [color.r, color.g, color.b],
        })
    });

    frame.mouse_tracking = state.terminal.is_mouse_tracking().unwrap_or(false);
    frame.alt_screen = matches!(state.terminal.active_screen(), Ok(Screen::Alternate));

    shared.mouse_tracking.store(frame.mouse_tracking, Ordering::Relaxed);
    shared.alt_screen.store(frame.alt_screen, Ordering::Relaxed);
    shared
        .cursor_blinking
        .store(frame.cursor.map(|c| c.blinking).unwrap_or(false), Ordering::Relaxed);

    let _ = snapshot.clean();

    let published = frame.clone();
    let first = shared.frame_gen.load(Ordering::SeqCst) == 0;
    *shared.frame.lock() = Some(Arc::new(published));
    shared.frame_gen.fetch_add(1, Ordering::SeqCst);
    shared.raise(EV_TEXT);
    let mut sample = String::new();
    for y in 0..frame.rows.min(3) {
        for x in 0..frame.cols {
            if let Some(cell) = frame.cell(x, y) {
                let cluster = frame.cluster(cell);
                if !cluster.is_empty() {
                    sample.push_str(cluster);
                }
            }
        }
    }
    let sample: String = sample.chars().take(40).collect();
    if first {
        crate::log::info(&format!(
            "first frame {}x{} cells={} cursor={:?} bg={:?} fg={:?} sample={:?}",
            frame.cols,
            frame.rows,
            frame.cells.len(),
            frame.cursor,
            frame.default_bg,
            frame.default_fg,
            sample
        ));
    }
    if !state.logged_content && !sample.trim().is_empty() {
        state.logged_content = true;
        crate::log::info(&format!(
            "first content frame {}x{} cursor={:?} sample={:?}",
            frame.cols, frame.rows, frame.cursor, sample
        ));
    }
}

pub fn shared_events(shared: &Shared, timeout_ms: u64) -> u32 {
    shared.wait_events(timeout_ms)
}
