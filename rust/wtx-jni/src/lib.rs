//! Jembatan JNI ke com.wtx.toolsgame.core.NativeCore. Tidak boleh panic melintasi batas JNI
//! (profile release memakai panic=abort), jadi semua jalur error mengembalikan nilai sentinel.

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jfloat, jint, jstring};
use jni::JNIEnv;

/// Persentase CPU antara dua baris /proc/stat; -1 bila tidak dapat dihitung.
#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_cpuPercent(
    mut env: JNIEnv,
    _c: JClass,
    prev: JString,
    cur: JString,
) -> jint {
    let (Ok(p), Ok(c)) = (env.get_string(&prev), env.get_string(&cur)) else { return -1 };
    let (p, c): (String, String) = (p.into(), c.into());
    match (wtx_core::parse_cpu_line(&p), wtx_core::parse_cpu_line(&c)) {
        (Some(a), Some(b)) => wtx_core::cpu_percent(a, b).map(|v| v as jint).unwrap_or(-1),
        _ => -1,
    }
}

/// FPS dari keluaran dumpsys latency; -1 bila data tidak cukup.
#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_fpsFromLatency(
    mut env: JNIEnv,
    _c: JClass,
    text: JString,
) -> jfloat {
    let Ok(t) = env.get_string(&text) else { return -1.0 };
    let t: String = t.into();
    wtx_core::fps_from_latency(&t).unwrap_or(-1.0)
}

/// SHA-256 heksadesimal dari byte array; string kosong bila gagal.
#[no_mangle]
pub extern "system" fn Java_com_wtx_toolsgame_core_NativeCore_sha256Hex(
    env: JNIEnv,
    _c: JClass,
    data: JByteArray,
) -> jstring {
    let Ok(bytes) = env.convert_byte_array(&data) else { return std::ptr::null_mut() };
    let hex = wtx_core::sha256_hex(&bytes);
    match env.new_string(hex) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}
