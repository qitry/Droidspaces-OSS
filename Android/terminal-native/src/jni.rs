use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::Ordering;

use jni::errors::LogErrorAndDefault;
use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong, jstring};
use jni::EnvUnowned;

use crate::render;
use crate::vt::{self, Session, Shared, SpawnParams, VtCommand};

static SESSIONS: parking_lot::Mutex<Option<HashMap<u64, Arc<Session>>>> =
    parking_lot::Mutex::new(None);
static NEXT_ID: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(1);

fn with_sessions<R>(f: impl FnOnce(&mut HashMap<u64, Arc<Session>>) -> R) -> R {
    let mut guard = SESSIONS.lock();
    let map = guard.get_or_insert_with(HashMap::new);
    f(map)
}

fn get_session(id: u64) -> Option<Arc<Session>> {
    with_sessions(|m| m.get(&id).cloned())
}

fn read_string(env: &mut jni::Env, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    s.try_to_string(env).unwrap_or_default()
}

fn read_string_array(env: &mut jni::Env, arr: &JObjectArray<JString>) -> Vec<String> {
    let len = arr.len(env).unwrap_or(0);
    let mut out = Vec::with_capacity(len);
    for i in 0..len {
        if let Ok(elem) = arr.get_element(env, i) {
            out.push(read_string(env, &elem));
        }
    }
    out
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeInit(
    mut unowned: EnvUnowned,
    _class: JClass,
) {
    let _ = unowned.with_env(|_env| -> jni::errors::Result<()> {
        crate::init();
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeConfigureFonts(
    mut unowned: EnvUnowned,
    _class: JClass,
    regular: JString,
    bold: JString,
    italic: JString,
    bold_italic: JString,
    custom: JString,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        crate::init();
        let regular = read_string(env, &regular);
        let bold = read_string(env, &bold);
        let italic = read_string(env, &italic);
        let bold_italic = read_string(env, &bold_italic);
        let custom = read_string(env, &custom);
        crate::font::configure(&regular, &bold, &italic, &bold_italic, &custom);
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeMeasureCell(
    mut unowned: EnvUnowned,
    _class: JClass,
    font_size: jfloat,
) -> jlong {
    unowned
        .with_env(|_env| -> jni::errors::Result<jlong> {
            crate::init();
            let (w, h) = crate::font::measure_cell(font_size);
            Ok(((w.to_bits() as u64) << 32 | h.to_bits() as u64) as jlong)
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeCreateSession(
    mut unowned: EnvUnowned,
    _class: JClass,
    shell: JString,
    cwd: JString,
    args: JObjectArray<JString>,
    env_arr: JObjectArray<JString>,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
    dark: jboolean,
    fg: jint,
    bg: jint,
    cursor: jint,
) -> jlong {
    unowned
        .with_env(|env| -> jni::errors::Result<jlong> {
            crate::init();
            let shell = read_string(env, &shell);
            let cwd = read_string(env, &cwd);
            let args = read_string_array(env, &args);
            let env_vec = read_string_array(env, &env_arr);
            let params = SpawnParams {
                shell,
                cwd,
                args,
                env: env_vec,
                cols: cols.max(1) as u16,
                rows: rows.max(1) as u16,
                cell_w: cell_w.max(1) as u32,
                cell_h: cell_h.max(1) as u32,
                dark,
                fg: fg as u32,
                bg: bg as u32,
                cursor: cursor as u32,
            };
            match vt::spawn(params) {
                Ok(session) => {
                    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
                    with_sessions(|m| {
                        m.insert(id, session);
                    });
                    Ok(id as jlong)
                }
                Err(e) => {
                    crate::log::error(&e);
                    Ok(-1)
                }
            }
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeDestroySession(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) {
    let session = with_sessions(|m| m.remove(&(id as u64)));
    if let Some(session) = session {
        render::detach_surface(id as u64);
        session.destroy();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeWrite(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    data: JByteArray,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        let bytes = env.convert_byte_array(&data)?;
        if let Some(session) = get_session(id as u64) {
            session.send(VtCommand::WritePty(bytes));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeWriteString(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    text: JString,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        let text = read_string(env, &text);
        if let Some(session) = get_session(id as u64) {
            session.send(VtCommand::WritePty(text.into_bytes()));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativePaste(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    text: JString,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        let text = read_string(env, &text);
        if let Some(session) = get_session(id as u64) {
            session.send(VtCommand::Paste(text));
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSendKey(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    key_code: jint,
    action: jint,
    mods: jint,
    text: JString,
    unshifted: jint,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        let text_str = read_string(env, &text);
        let text = if text_str.is_empty() {
            None
        } else {
            Some(text_str)
        };
        let unshifted = if unshifted > 0 {
            char::from_u32(unshifted as u32)
        } else {
            None
        };
        if let Some(session) = get_session(id as u64) {
            session.send(VtCommand::Key {
                key_code,
                action,
                mods: mods as u16,
                text,
                unshifted,
            });
        }
        Ok(())
    });
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSendMouse(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    action: jint,
    button: jint,
    mods: jint,
    x: jfloat,
    y: jfloat,
    screen_w: jint,
    screen_h: jint,
    cell_w: jint,
    cell_h: jint,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::Mouse {
            action,
            button,
            mods: mods as u16,
            x,
            y,
            screen_w: screen_w.max(1) as u32,
            screen_h: screen_h.max(1) as u32,
            cell_w: cell_w.max(1) as u32,
            cell_h: cell_h.max(1) as u32,
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeFocus(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    focused: jboolean,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::Focus(focused));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeResize(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    cols: jint,
    rows: jint,
    cell_w: jint,
    cell_h: jint,
    font_size: jfloat,
) {
    if let Some(session) = get_session(id as u64) {
        session
            .shared
            .font_size_bits
            .store(font_size.to_bits(), Ordering::Relaxed);
        session
            .shared
            .cell_w
            .store(cell_w.max(1) as u32, Ordering::Relaxed);
        session
            .shared
            .cell_h
            .store(cell_h.max(1) as u32, Ordering::Relaxed);
        session.send(VtCommand::Resize {
            cols: cols.max(1) as u16,
            rows: rows.max(1) as u16,
            cell_w: cell_w.max(1) as u32,
            cell_h: cell_h.max(1) as u32,
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeScroll(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    delta: jint,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::Scroll(delta as isize));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSelectStart(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    x: jint,
    y: jint,
    kind: jint,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::SelectStart {
            x: x.max(0) as u16,
            y: y.max(0) as u16,
            kind,
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSelectUpdate(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    x: jint,
    y: jint,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::SelectUpdate {
            x: x.max(0) as u16,
            y: y.max(0) as u16,
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSelectClear(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::SelectClear);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSelectAll(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::SelectAll);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeCopySelection(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jstring {
    unowned
        .with_env(|env| -> jni::errors::Result<jstring> {
            let text = get_session(id as u64).and_then(|s| s.copy_selection());
            match text {
                Some(text) => {
                    let s = env.new_string(text)?;
                    Ok(JObject::from(s).into_raw() as jstring)
                }
                None => Ok(std::ptr::null_mut()),
            }
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSetTheme(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    dark: jboolean,
    fg: jint,
    bg: jint,
    cursor: jint,
) {
    if let Some(session) = get_session(id as u64) {
        session.send(VtCommand::SetTheme {
            dark,
            fg: fg as u32,
            bg: bg as u32,
            cursor: cursor as u32,
        });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeAttachSurface(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    surface: JObject,
    width: jint,
    height: jint,
) -> jboolean {
    let raw = surface.as_raw() as *mut std::ffi::c_void;
    unowned
        .with_env(|env| -> jni::errors::Result<jboolean> {
            let env_raw = env.get_raw() as *mut std::ffi::c_void;
            Ok(render::attach_surface(
                id as u64,
                env_raw,
                raw,
                width.max(1) as u32,
                height.max(1) as u32,
            ))
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeDetachSurface(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) {
    render::detach_surface(id as u64);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeResizeSurface(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    width: jint,
    height: jint,
) -> jboolean {
    render::resize_surface(id as u64, width.max(1) as u32, height.max(1) as u32)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSurfaceInvalidated(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jboolean {
    render::surface_invalidated(id as u64)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeRenderFrame(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    width: jint,
    height: jint,
    blink_on: jboolean,
    force: jboolean,
) -> jboolean {
    unowned
        .with_env(|_env| -> jni::errors::Result<jboolean> {
            let Some(session) = get_session(id as u64) else {
                return Ok(false);
            };
            Ok(render::render_frame(
                &session,
                id as u64,
                width.max(1) as u32,
                height.max(1) as u32,
                blink_on,
                force,
            ))
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeWaitForFrame(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    last_gen: jlong,
    timeout_ms: jint,
) -> jlong {
    let Some(session) = get_session(id as u64) else {
        if timeout_ms > 0 {
            std::thread::sleep(std::time::Duration::from_millis(timeout_ms as u64));
        }
        return last_gen;
    };
    session
        .shared
        .wait_frame(last_gen as u64, timeout_ms.max(0) as u64) as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeWaitForEvent(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
    timeout_ms: jint,
) -> jint {
    let Some(session) = get_session(id as u64) else {
        if timeout_ms > 0 {
            std::thread::sleep(std::time::Duration::from_millis(timeout_ms as u64));
        }
        return vt::EV_FINISHED as jint;
    };
    session
        .shared
        .wait_events(timeout_ms.max(0) as u64) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativePollEvent(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jint {
    let Some(session) = get_session(id as u64) else {
        return 0;
    };
    session.shared.take_events() as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeGetTitle(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jstring {
    unowned
        .with_env(|env| -> jni::errors::Result<jstring> {
            let title = get_session(id as u64)
                .map(|s| s.shared.title.lock().clone())
                .unwrap_or_default();
            let s = env.new_string(title)?;
            Ok(JObject::from(s).into_raw() as jstring)
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeTakeClipboard(
    mut unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jstring {
    unowned
        .with_env(|env| -> jni::errors::Result<jstring> {
            let text = get_session(id as u64)
                .and_then(|s| s.shared.clipboard.lock().take());
            match text {
                Some(text) => {
                    let s = env.new_string(text)?;
                    Ok(JObject::from(s).into_raw() as jstring)
                }
                None => Ok(std::ptr::null_mut()),
            }
        })
        .resolve::<LogErrorAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeIsRunning(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jboolean {
    match get_session(id as u64) {
        Some(session) => session.shared.running.load(Ordering::SeqCst),
        None => false,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeIsFinished(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jboolean {
    match get_session(id as u64) {
        Some(session) => session.shared.finished.load(Ordering::SeqCst),
        None => true,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeExitCode(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jint {
    match get_session(id as u64) {
        Some(session) => session.shared.exit_code.load(Ordering::SeqCst),
        None => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeFinishIfRunning(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) {
    if let Some(session) = get_session(id as u64) {
        session.kill();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeIsMouseTracking(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jboolean {
    match get_session(id as u64) {
        Some(session) => session.shared.mouse_tracking.load(Ordering::Relaxed),
        None => false,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeIsAltScreen(
    _unowned: EnvUnowned,
    _class: JClass,
    id: jlong,
) -> jboolean {
    match get_session(id as u64) {
        Some(session) => session.shared.alt_screen.load(Ordering::Relaxed),
        None => false,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_droidspaces_app_ui_terminal_nativebridge_TerminalNative_nativeSetLogFile(
    mut unowned: EnvUnowned,
    _class: JClass,
    path: JString,
) {
    let _ = unowned.with_env(|env| -> jni::errors::Result<()> {
        crate::init();
        let path = read_string(env, &path);
        crate::log::set_log_file(&path);
        crate::log::info(&format!("log file set: {path}"));
        Ok(())
    });
}

#[allow(dead_code)]
fn _shared_type_check(_s: &Shared) {}
