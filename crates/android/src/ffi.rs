//! JNI entry points and native context ownership.

use std::path::{Path, PathBuf};
use std::sync::OnceLock;

use jni::objects::{GlobalRef, JClass, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::{JNIEnv, JavaVM};
use sweet_engine::{UserDictionary, alpha_feedback, user_dict::DEFAULT_POS};

use super::{
    Context, FIELD, cancel_refine, converter, feedback_debug, init, init_paths, pack_zenz,
    refine, refresh_converter, zenzlite_active,
};
use crate::aquos::{AquosKeypad, InputMode, Layout};

fn guard<T>(default: T, f: impl FnOnce() -> T) -> T {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)).unwrap_or(default)
}

fn clear_exception(env: &mut JNIEnv) {
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_clear();
    }
}

fn to_string(env: &mut JNIEnv, s: &JString) -> String {
    match env.get_string(s) {
        Ok(text) => text.into(),
        Err(_) => {
            clear_exception(env);
            String::new()
        }
    }
}

fn to_java(env: &mut JNIEnv, s: Option<String>) -> jstring {
    let Some(s) = s else {
        return std::ptr::null_mut();
    };
    match env.new_string(s) {
        Ok(s) => s.into_raw(),
        Err(_) => {
            clear_exception(env);
            std::ptr::null_mut()
        }
    }
}

unsafe fn ctx<'a>(p: jlong) -> Option<&'a mut Context> {
    if p == 0 {
        None
    } else {
        Some(unsafe { &mut *(p as *mut Context) })
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_init(
    mut env: JNIEnv,
    class: JClass,
    dict: JString,
    files_dir: JString,
) -> jboolean {
    register_uploader(&mut env, &class);
    let dict = to_string(&mut env, &dict);
    let files = to_string(&mut env, &files_dir);
    guard(false, || init(PathBuf::from(dict), &files)) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_resolveEngineOptions(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jstring {
    let path = to_string(&mut env, &path);
    let resolved = guard(None, || {
        let p = Path::new(&path);
        let opts = if p
            .file_name()
            .is_some_and(|n| n == sweet_engine::config_toml::CONFIG_FILE_NAME)
            && let Some(dir) = p.parent()
        {
            let (table, _) = sweet_engine::config_toml::load_table_in(dir);
            table
                .get("options")
                .and_then(|v| v.as_table())
                .map(sweet_engine::config_toml::options_from_table)
                .unwrap_or_default()
        } else {
            sweet_engine::paths::read_options(p).unwrap_or_default()
        };
        Some(opts.to_text())
    });
    to_java(&mut env, resolved)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_setEngineOption(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    key: JString,
    value: JString,
) -> jboolean {
    let path = to_string(&mut env, &path);
    let key = to_string(&mut env, &key);
    let value = to_string(&mut env, &value);
    guard(false, || {
        sweet_engine::config_toml::set_option_in_file(Path::new(&path), &key, &value).is_ok()
    }) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_releaseMemory(_: JNIEnv, _: JClass) {
    guard((), crate::release_memory);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_create(_: JNIEnv, _: JClass) -> jlong {
    guard(0, || Box::into_raw(Box::new(Context::new())) as jlong)
}

/// # Safety
/// `p` comes from `create` and is not used afterwards.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_free(_: JNIEnv, _: JClass, p: jlong) {
    if p != 0 {
        guard((), || drop(unsafe { Box::from_raw(p as *mut Context) }));
    }
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_key(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    code: jint,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || c.key(code));
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_symbol(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    code: jint,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || c.symbol(char::from_u32(code as u32)?));
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_select(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    index: jint,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || {
        Some(if index < 0 {
            c.snapshot()
        } else {
            c.select(index as usize)
        })
    });
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_privateMode(
    _: JNIEnv,
    _: JClass,
    p: jlong,
) -> jboolean {
    let Some(c) = (unsafe { ctx(p) }) else {
        return 0;
    };
    guard(false, || c.private_mode()) as jboolean
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_backspaceReopens(
    _: JNIEnv,
    _: JClass,
    p: jlong,
) -> jboolean {
    let Some(c) = (unsafe { ctx(p) }) else {
        return 0;
    };
    u8::from(guard(false, || c.backspace_reopens()))
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_reopenCommit(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    text: JString,
) -> jstring {
    let text = to_string(&mut env, &text);
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || c.reopen_commit(&text));
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_undoCommit(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    text: JString,
) -> jstring {
    let text = to_string(&mut env, &text);
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || c.undo_commit(&text));
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_commitAll(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || Some(c.commit_all()));
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_reset(_: JNIEnv, _: JClass, p: jlong) {
    let Some(c) = (unsafe { ctx(p) }) else { return };
    guard((), || c.reset());
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_reloadOptions(
    _: JNIEnv,
    _: JClass,
    p: jlong,
) {
    let Some(c) = (unsafe { ctx(p) }) else { return };
    guard((), || c.reload_options());
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_converting(
    _: JNIEnv,
    _: JClass,
    p: jlong,
) -> jboolean {
    let Some(c) = (unsafe { ctx(p) }) else {
        return 0;
    };
    guard(false, || c.converting()) as jboolean
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_setLeftContext(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    text: JString,
) {
    let Some(c) = (unsafe { ctx(p) }) else { return };
    let t = to_string(&mut env, &text);
    guard((), || c.set_left_context(&t));
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_liveRequest(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || {
        c.live_request().map(|(r, l)| format!("{r}{FIELD}{l}"))
    });
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_liveLowLoadBlocked(
    _: JNIEnv,
    _: JClass,
    p: jlong,
) -> jboolean {
    let Some(c) = (unsafe { ctx(p) }) else {
        return 0;
    };
    guard(false, || c.live_low_load_blocked()) as jboolean
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_cloudReading(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    to_java(&mut env, guard(None, || c.cloud_reading()))
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_applyCloud(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    reading: JString,
    items: JString,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let reading = to_string(&mut env, &reading);
    let items = to_string(&mut env, &items);
    let snapshot = guard(None, || c.apply_cloud(&reading, &items));
    to_java(&mut env, snapshot)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_liveCommitRequest(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let s = guard(None, || {
        c.live_commit_request()
            .map(|(r, l)| format!("{r}{FIELD}{l}"))
    });
    to_java(&mut env, s)
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_commitRefinedLive(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    reading: JString,
    left: JString,
    surface: JString,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let reading = to_string(&mut env, &reading);
    let left = to_string(&mut env, &left);
    let surface = to_string(&mut env, &surface);
    let s = guard(None, || c.commit_refined_live(&reading, &left, &surface));
    to_java(&mut env, s)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_refine(
    mut env: JNIEnv,
    _: JClass,
    reading: JString,
    left: JString,
) -> jstring {
    let reading = to_string(&mut env, &reading);
    let left = to_string(&mut env, &left);
    let s = guard(None, || refine(&reading, &left));
    to_java(&mut env, s)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_cancelRefine(_: JNIEnv, _: JClass) {
    guard((), cancel_refine);
}

/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_applyLive(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    reading: JString,
    surface: JString,
) -> jstring {
    let Some(c) = (unsafe { ctx(p) }) else {
        return std::ptr::null_mut();
    };
    let reading = to_string(&mut env, &reading);
    let surface = to_string(&mut env, &surface);
    let s = guard(None, || c.apply_live(&reading, &surface));
    to_java(&mut env, s)
}

/// Returns null on success, else the error.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_packZenz(
    mut env: JNIEnv,
    _: JClass,
    hf_dir: JString,
    out: JString,
) -> jstring {
    let dir = to_string(&mut env, &hf_dir);
    let out = to_string(&mut env, &out);
    let r = guard(Err("panicked".to_string()), || {
        pack_zenz(Path::new(&dir), Path::new(&out))
    });
    to_java(&mut env, r.err())
}

/// Whether the converter runs with the zenz model now.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_zenzActive(_: JNIEnv, _: JClass) -> jboolean {
    guard(false, || {
        refresh_converter();
        converter().is_some_and(|c| c.has_reranker())
    }) as jboolean
}

/// Marks the field as private (see [`Context::set_private`]).
/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_setPrivate(
    _: JNIEnv,
    _: JClass,
    p: jlong,
    on: jboolean,
) {
    let Some(c) = (unsafe { ctx(p) }) else { return };
    guard((), || c.set_private(on != 0));
}

/// Lists the reading and surface of each user dictionary entry as TSV.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_userWords(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jstring {
    let path = to_string(&mut env, &path);
    let words = guard(None, || {
        use std::fmt::Write;

        let mut rows = String::new();
        for word in UserDictionary::try_with_file(path).ok()?.words() {
            let _ = writeln!(rows, "{}\t{}", word.reading, word.surface);
        }
        Some(rows)
    });
    to_java(&mut env, words)
}

/// Registers, edits or deletes a word, returning a Japanese error or null.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_updateUserWord(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    old_reading: JString,
    old_surface: JString,
    reading: JString,
    surface: JString,
    remove: jboolean,
) -> jstring {
    let path = to_string(&mut env, &path);
    let old_reading = to_string(&mut env, &old_reading);
    let old_surface = to_string(&mut env, &old_surface);
    let reading = to_string(&mut env, &reading);
    let surface = to_string(&mut env, &surface);
    let error = guard(
        Some("ユーザー辞書を更新できませんでした".into()),
        || {
            let Ok(mut dict) = UserDictionary::try_with_file(path) else {
                return Some("ユーザー辞書を読み込めませんでした".into());
            };
            if old_reading.is_empty() && remove == 0 {
                return dict
                    .add(&reading, &surface, DEFAULT_POS, "")
                    .err()
                    .map(|error| error.to_string());
            }
            let Some(index) = dict
                .words()
                .iter()
                .position(|word| word.reading == old_reading && word.surface == old_surface)
            else {
                return Some("この単語はユーザー辞書にありません".into());
            };
            if remove != 0 {
                return dict
                    .remove(index)
                    .err()
                    .map(|_| "単語を削除できませんでした".into());
            }
            let original = dict.words()[index].clone();
            dict.replace(index, &reading, &surface, &original.pos, &original.comment)
                .err()
                .map(|error| error.to_string())
        },
    );
    to_java(&mut env, error)
}

/// The user history at `path`, with the `history.dat` that
/// v1.0.0-beta.8 wrote beside it merged in.
fn history_at(path: String) -> sweet_engine::UserHistory {
    let legacy = std::path::Path::new(&path).with_file_name("history.dat");
    sweet_engine::UserHistory::with_file(path).with_legacy_file(legacy)
}

/// How many words the user history at `path` holds.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_learnedCount(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jint {
    let path = to_string(&mut env, &path);
    guard(0, || history_at(path).len() as jint)
}

/// Forgets what the user history at `path` learned in the last `secs`
/// seconds, or everything when `secs` is 0 or less. Returns how many words
/// went, or -1 on failure. A running converter rereads the changed file.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_forgetLearned(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    secs: jlong,
) -> jint {
    let path = to_string(&mut env, &path);
    guard(-1, || {
        let mut h = history_at(path);
        let n = h.len();
        let r = if secs > 0 {
            h.forget_recent(std::time::Duration::from_secs(secs as u64))
        } else {
            h.clear().map(|()| n)
        };
        r.map_or(-1, |n| n as jint)
    })
}

/// The JVM and the `Native` class, for uploading Alpha feedback from the
/// engine's worker thread. A thread attached from native code cannot look up
/// app classes by name, so the class is kept from `init`.
static JAVA: OnceLock<(JavaVM, GlobalRef)> = OnceLock::new();

fn register_uploader(env: &mut JNIEnv, class: &JClass) {
    if JAVA.get().is_some() {
        return;
    }
    let Ok(vm) = env.get_java_vm() else {
        clear_exception(env);
        return;
    };
    let Ok(class) = env.new_global_ref(class) else {
        clear_exception(env);
        return;
    };
    if JAVA.set((vm, class)).is_ok() {
        alpha_feedback::set_uploader(upload);
    }
}

/// Calls `Native.upload(url, body)` (HttpsURLConnection) on the
/// calling worker thread.
fn upload(url: &str, body: &str) -> std::io::Result<()> {
    let fail = |what: &str| std::io::Error::other(format!("feedback upload: {what}"));
    let (vm, class) = JAVA.get().ok_or_else(|| fail("no JVM"))?;
    let mut env = vm.attach_current_thread().map_err(|_| fail("attach"))?;
    let class: &JClass = class.as_obj().into();
    let Ok(url) = env.new_string(url) else {
        clear_exception(&mut env);
        return Err(fail("url"));
    };
    let Ok(body) = env.new_string(body) else {
        clear_exception(&mut env);
        return Err(fail("body"));
    };
    let sent = env
        .call_static_method(
            class,
            "upload",
            "(Ljava/lang/String;Ljava/lang/String;)I",
            &[JValue::Object(&url), JValue::Object(&body)],
        )
        .and_then(|v| v.i());
    clear_exception(&mut env);
    match sent {
        Ok(code) if (200..300).contains(&code) => Ok(()),
        Ok(-1) => Err(std::io::Error::other("接続できませんでした")),
        Ok(code) => Err(std::io::Error::other(format!("HTTP {code}"))),
        Err(_) => Err(fail("Java call failed")),
    }
}

/// Whether the field may contribute Alpha feedback (see
/// [`Context::set_feedback_field`]).
///
/// # Safety
/// `p` is a live context.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_setFeedbackField(
    _: JNIEnv,
    _: JClass,
    p: jlong,
    on: jboolean,
    input_type: jint,
) {
    let Some(c) = (unsafe { ctx(p) }) else { return };
    guard((), || c.set_feedback_field(on != 0, input_type));
}

/// Sends pending feedback without waiting for the batch window.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackFlush(
    mut env: JNIEnv,
    class: JClass,
) {
    register_uploader(&mut env, &class);
    guard((), alpha_feedback::flush_soon);
}

/// The compiled-in feedback destination, or null when this build cannot send.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackEndpoint(
    mut env: JNIEnv,
    _: JClass,
) -> jstring {
    let url = guard(None, || alpha_feedback::endpoint().map(str::to_owned));
    to_java(&mut env, url)
}

/// Whether the consent file at `path` holds a valid consent.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackConsented(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jboolean {
    let path = to_string(&mut env, &path);
    guard(false, || {
        alpha_feedback::consent_at(Path::new(&path)).is_some()
    }) as jboolean
}

/// Records consent to the current privacy policy at `path`. Returns whether
/// it was saved.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackEnable(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jboolean {
    let path = to_string(&mut env, &path);
    guard(false, || {
        alpha_feedback::enable_at(Path::new(&path)).is_ok()
    }) as jboolean
}

/// The privacy policy version that consent covers.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackPolicyVersion(
    _: JNIEnv,
    _: JClass,
) -> jint {
    alpha_feedback::POLICY_VERSION as jint
}

/// The URL of the privacy policy the consent screen links to.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackPolicyUrl(
    mut env: JNIEnv,
    _: JClass,
) -> jstring {
    let url = guard(None, || Some(alpha_feedback::POLICY_URL.to_owned()));
    to_java(&mut env, url)
}

/// Withdraws consent. Returns whether no consent remains.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackDisable(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
) -> jboolean {
    let path = to_string(&mut env, &path);
    guard(false, || {
        alpha_feedback::disable_at(Path::new(&path)).is_ok()
    }) as jboolean
}

/// The Alpha feedback state for the debug menu (no conversion text).
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackDebug(
    mut env: JNIEnv,
    _: JClass,
    consent_file: JString,
) -> jstring {
    let path = to_string(&mut env, &consent_file);
    let report = guard(None, || Some(feedback_debug(Path::new(&path))));
    to_java(&mut env, report)
}

/// Sends a fixed test record with the consent at `path`; false without consent.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_feedbackSendTest(
    mut env: JNIEnv,
    class: JClass,
    path: JString,
) -> jboolean {
    register_uploader(&mut env, &class);
    let path = to_string(&mut env, &path);
    guard(false, || alpha_feedback::send_test_at(Path::new(&path))) as jboolean
}

/// Whether conversion currently uses the compact ZenzLite reranker.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_zenzliteActive(
    _: JNIEnv,
    _: JClass,
) -> jboolean {
    guard(false, || {
        refresh_converter();
        zenzlite_active()
    }) as jboolean
}

/// Runtime 「辞書・モデル切替」: applies a dictionary file and a model file
/// right away (`modelPath` empty = no reranker). Returns U+001F-separated
/// fields: `OK|FALLBACK|ERROR`, dict path, model path, `zl|none`, message.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_switchAssets(
    mut env: JNIEnv,
    _: JClass,
    dict_path: JString,
    model_path: JString,
    files_dir: JString,
) -> jstring {
    let dict = to_string(&mut env, &dict_path);
    let model = to_string(&mut env, &model_path);
    let files = to_string(&mut env, &files_dir);
    let status = guard(
        "ERROR\u{1f}\u{1f}\u{1f}\u{1f}内部エラー".to_string(),
        || {
            if dict.trim().is_empty() {
                return "ERROR\u{1f}\u{1f}\u{1f}\u{1f}辞書が指定されていません".to_string();
            }
            if files.trim().is_empty() {
                return "ERROR\u{1f}\u{1f}\u{1f}\u{1f}保存先が指定されていません".to_string();
            }
            init_paths(&files);
            let model = (!model.trim().is_empty()).then(|| PathBuf::from(&model));
            crate::switch_assets(Path::new(&dict), model.as_deref())
        },
    );
    to_java(&mut env, Some(status))
}

/// The active asset state: dict path, model path, `zl|none`, neural, zenzlite.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_assetsInfo(
    mut env: JNIEnv,
    _: JClass,
) -> jstring {
    let info = guard(String::new(), crate::assets_info);
    to_java(&mut env, Some(info))
}

// ---- AQUOSケータイ3 keypad (ケータイ入力 / ポベル入力) ----

unsafe fn keypad<'a>(p: jlong) -> Option<&'a mut AquosKeypad> {
    if p == 0 {
        None
    } else {
        Some(unsafe { &mut *(p as *mut AquosKeypad) })
    }
}

/// Creates a keypad state machine (handle released with `aquosFree`).
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_aquosCreate(
    _: JNIEnv,
    _: JClass,
    layout: jint,
    mode: jint,
) -> jlong {
    guard(0, || {
        Box::into_raw(Box::new(AquosKeypad::new(
            Layout::from_code(layout),
            InputMode::from_code(mode),
        ))) as jlong
    })
}

/// # Safety
/// `p` comes from `aquosCreate` and is not used afterwards.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosFree(_: JNIEnv, _: JClass, p: jlong) {
    if p != 0 {
        guard((), || drop(unsafe { Box::from_raw(p as *mut AquosKeypad) }));
    }
}

/// Sets the layout (0 ケータイ, 1 ポベル, 2 通常) and input mode (0 あ漢 .. 10 ＡＢＣ).
/// # Safety
/// `p` is a live keypad handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosConfigure(
    _: JNIEnv,
    _: JClass,
    p: jlong,
    layout: jint,
    mode: jint,
) -> () {
    guard((), || {
        if let Some(k) = unsafe { keypad(p) } {
            k.configure(Layout::from_code(layout), InputMode::from_code(mode));
        }
    });
}

/// Tells the keypad state machine whether the engine has composing text, so
/// the right soft key chooses 変換 (composing) or the emoji picker (idle).
/// # Safety
/// `p` is a live keypad handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosSetComposing(
    _: JNIEnv,
    _: JClass,
    p: jlong,
    on: jboolean,
) {
    guard((), || {
        if let Some(k) = unsafe { keypad(p) } {
            k.set_composing(on != 0);
        }
    });
}

/// Handles one key (0-9 digits, 10 *, 11 #, 12 right, 13 left, 14 center,
/// 15 clear, 16 layout, 17 文字/Shift, 18 up, 19 down, 20 clear-all,
/// 21 left-soft short, 22 left-soft long, 23 right-soft) and returns the
/// outcome snapshot.
/// # Safety
/// `p` is a live keypad handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosKey(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    key: jint,
    now_ms: jlong,
) -> jstring {
    let snapshot = guard(None, || {
        let k = unsafe { keypad(p) }?;
        Some(k.key(key, now_ms.max(0) as u64).snapshot())
    });
    to_java(&mut env, snapshot)
}

/// Auto-commit timer tick; returns the outcome snapshot.
/// # Safety
/// `p` is a live keypad handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosTick(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
    now_ms: jlong,
) -> jstring {
    let snapshot = guard(None, || {
        let k = unsafe { keypad(p) }?;
        Some(k.tick(now_ms.max(0) as u64).snapshot())
    });
    to_java(&mut env, snapshot)
}

/// Flushes a pending direct-mode character when the field ends; returns the
/// text to commit or null.
/// # Safety
/// `p` is a live keypad handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_aquosFlush(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let text = guard(None, || {
        let k = unsafe { keypad(p) }?;
        let t = k.flush();
        (!t.is_empty()).then_some(t)
    });
    to_java(&mut env, text)
}

/// Maps an Android `KeyEvent.KEYCODE_*` to the 12-key settings jump index
/// (0..11 in the order `1 2 3 4 5 6 7 8 9 * 0 #`), or -1 when the key is not
/// one of the 12. Shared with the settings screen so the order lives in one
/// place (tested in `aquos::tests`).
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_aquosJumpIndex(
    _: JNIEnv,
    _: JClass,
    keycode: jint,
) -> jint {
    crate::aquos::jump_index(keycode)
}

/// Whether the Android key belongs to the phone itself (AQUOSケータイ3
/// measured: camera/TV F4=134, external display light F9=139, call CALL=5,
/// end call, volume, power, camera, headset) and must pass straight through
/// the IME to Android without being consumed.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_aquosPassThrough(
    _: JNIEnv,
    _: JClass,
    keycode: jint,
) -> jboolean {
    u8::from(crate::aquos::os_passthrough_key(keycode))
}

/// Cycles the voiced / semi-voiced / small / letter-case variant of the last
/// character unit `last` (`は`, `ば`, `ﾊ`, `ﾊ\u{ff9e}`, `a`, ...). Returns
/// `index\u{1f}kind\u{1f}text` (kind = `kana` / `latin`), or null when the
/// character has no variant.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_aquosCycleVariant(
    mut env: JNIEnv,
    _: JClass,
    last: JString,
    forward: jboolean,
) -> jstring {
    let last = to_string(&mut env, &last);
    let result = guard(None, || {
        crate::aquos::cycle_char_variant(&last, forward != 0)
            .map(|c| format!("{}\u{1f}{}\u{1f}{}", c.index, c.kind.id(), c.text))
    });
    to_java(&mut env, result)
}

/// Whether an Android keycode acts as the 「文字」 (Shift) key: SWITCH_CHARSET
/// (95), LANGUAGE_SWITCH (204), F3 (133, AQUOSケータイ3 文字 key), or the
/// custom code chosen in the settings. (F1=131 left soft and F2=132 right soft
/// are not Shift keys.)
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_sweetime_Native_aquosIsShiftKey(
    _: JNIEnv,
    _: JClass,
    keycode: jint,
    custom: jint,
) -> jboolean {
    u8::from(crate::aquos::is_shift_key(keycode, custom))
}

/// The kana reading being composed (`は`), or null when idle. Used by the
/// hardware keypad to cycle the last character after the auto-commit timeout.
/// # Safety
/// `p` is a live context handle.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_io_github_sweetime_Native_readingKana(
    mut env: JNIEnv,
    _: JClass,
    p: jlong,
) -> jstring {
    let reading = guard(None, || unsafe { ctx(p) }.and_then(|c| c.reading_kana()));
    to_java(&mut env, reading)
}
