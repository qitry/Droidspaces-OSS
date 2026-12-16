pub mod font;
pub mod frame;
pub mod jni;
pub mod keymap;
pub mod log;
pub mod pty;
pub mod render;
pub mod vt;

use std::sync::Once;

static INIT: Once = Once::new();

pub fn init() {
    INIT.call_once(|| {
        log::init();
        // System handlers must be installed before any libghostty-vt call.
        let _ = libghostty_vt::sys::LOGGER.install_with(|| Box::leak(Box::new(Logger)));
        let _ = libghostty_vt::sys::PNG_DECODER
            .install_with(|| Box::leak(Box::new(libghostty_vt::sys::RustPngDecoder::new())));
        let _ = libghostty_vt::sys::SECURE_RANDOM_SOURCE
            .install_with(|| Box::leak(Box::new(RandomSource)));
    });
}

struct RandomSource;

impl libghostty_vt::sys::SecureRandomSource for RandomSource {
    fn fill(&self, buf: &mut [u8]) -> bool {
        use std::io::Read;
        let Ok(mut file) = std::fs::File::open("/dev/urandom") else {
            return false;
        };
        file.read_exact(buf).is_ok()
    }
}

struct Logger;

impl libghostty_vt::sys::Logger for Logger {
    fn log(&self, level: libghostty_vt::sys::Level, scope: &str, message: &str) {
        let prio = match level {
            libghostty_vt::sys::Level::Error => 6,
            libghostty_vt::sys::Level::Warning => 5,
            libghostty_vt::sys::Level::Info => 4,
            libghostty_vt::sys::Level::Debug => 3,
            _ => 4,
        };
        crate::log::log_raw(prio, "GhosttyVT", &format!("{scope}: {message}"));
    }
}
