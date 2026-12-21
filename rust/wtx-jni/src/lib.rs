//! Jembatan JNI ke com.wtx.toolsgame.core.NativeCore. Tidak boleh panic melintasi batas JNI
//! (profile release memakai panic=abort), jadi semua jalur error mengembalikan nilai sentinel.
//! Daftar string dipertukarkan sebagai teks dipisah newline.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jfloat, jint, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

fn arg(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(|j| j.into())
}

fn lines(s: &str) -> Vec<String> {
    s.lines().map(|l| l.trim().to_string()).filter(|l| !l.is_empty()).collect()
}

fn ret(env: &JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_cpuPercent(
    mut env: JNIEnv, _c: JClass, prev: JString, cur: JString,
) -> jint {
    let (Some(p), Some(c)) = (arg(&mut env, &prev), arg(&mut env, &cur)) else { return -1 };
    match (wtx_core::parse_cpu_line(&p), wtx_core::parse_cpu_line(&c)) {
        (Some(a), Some(b)) => wtx_core::cpu_percent(a, b).map(|v| v as jint).unwrap_or(-1),
        _ => -1,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_fpsFromLatency(
    mut env: JNIEnv, _c: JClass, text: JString,
) -> jfloat {
    let Some(t) = arg(&mut env, &text) else { return -1.0 };
    wtx_core::fps_from_latency(&t).unwrap_or(-1.0)
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_sha256Hex(
    env: JNIEnv, _c: JClass, data: JByteArray,
) -> jstring {
    let Ok(bytes) = env.convert_byte_array(&data) else { return std::ptr::null_mut() };
    ret(&env, wtx_core::sha256_hex(&bytes))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_lruCached(
    mut env: JNIEnv, _c: JClass, text: JString,
) -> jstring {
    let Some(t) = arg(&mut env, &text) else { return ret(&env, String::new()) };
    ret(&env, wtx_core::policy::lru_cached(&t).join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_lruActive(
    mut env: JNIEnv, _c: JClass, text: JString,
) -> jstring {
    let Some(t) = arg(&mut env, &text) else { return ret(&env, String::new()) };
    ret(&env, wtx_core::policy::lru_active(&t).join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_fgServices(
    mut env: JNIEnv, _c: JClass, text: JString,
) -> jstring {
    let Some(t) = arg(&mut env, &text) else { return ret(&env, String::new()) };
    ret(&env, wtx_core::policy::fg_services(&t).join("\n"))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_selectForceClose(
    mut env: JNIEnv, _c: JClass,
    cached: JString, active: JString, fg: JString, recent: JString, protected: JString, limit: jint,
) -> jstring {
    let (Some(a), Some(b), Some(c), Some(d), Some(e)) = (
        arg(&mut env, &cached), arg(&mut env, &active), arg(&mut env, &fg),
        arg(&mut env, &recent), arg(&mut env, &protected),
    ) else { return ret(&env, String::new()) };
    let r = wtx_core::policy::select_force_close(
        &lines(&a), &lines(&b), &lines(&c), &lines(&d), &lines(&e), limit.max(0) as usize,
    );
    ret(&env, r.join("\n"))
}

/// UID paket; -1 bila tidak ditemukan.
#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_parseUid(
    mut env: JNIEnv, _c: JClass, text: JString, pkg: JString,
) -> jint {
    let (Some(t), Some(p)) = (arg(&mut env, &text), arg(&mut env, &pkg)) else { return -1 };
    wtx_core::policy::parse_uid(&t, &p).map(|u| u as jint).unwrap_or(-1)
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_cacheScript(
    mut env: JNIEnv, _c: JClass, skip: JString,
) -> jstring {
    let Some(s) = arg(&mut env, &skip) else { return ret(&env, String::new()) };
    ret(&env, wtx_core::policy::cache_script(&lines(&s)))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_shouldThrottle(
    _env: JNIEnv, _c: JClass, temp: jfloat, mode: jint,
) -> jboolean {
    if wtx_core::policy::should_throttle(temp, mode.clamp(0, 255) as u8) { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_fixedPerfAllowed(
    _env: JNIEnv, _c: JClass, temp: jfloat, battery: jint,
) -> jboolean {
    if wtx_core::policy::fixed_perf_allowed(temp, battery) { JNI_TRUE } else { JNI_FALSE }
}
