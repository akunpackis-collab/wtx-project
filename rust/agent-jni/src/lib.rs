//! Jembatan JNI ke com.wtx.aiagent.core.Native.
//! Decoder dipegang sebagai handle (pointer Box) yang dimiliki satu thread stream.
//! Tidak ada panic melintasi batas JNI (release memakai panic=abort); jalur error mengembalikan sentinel.

use agent_core::{calc, decode::{Decoder, Kind}, wire};
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jint, jlong, jstring};
use jni::JNIEnv;

fn ret(env: &JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

fn arg(env: &mut JNIEnv, s: &JString) -> Option<String> {
    env.get_string(s).ok().map(|j| j.into())
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_streamNew(_env: JNIEnv, _c: JClass, kind: jint) -> jlong {
    Box::into_raw(Box::new(Decoder::new(Kind::from_i32(kind)))) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_streamFeed(
    env: JNIEnv, _c: JClass, h: jlong, data: JByteArray, len: jint,
) -> jstring {
    if h == 0 {
        return ret(&env, String::new());
    }
    let Ok(bytes) = env.convert_byte_array(&data) else { return ret(&env, String::new()) };
    let n = (len.max(0) as usize).min(bytes.len());
    // SAFETY: handle dibuat oleh streamNew dan belum di-free; dipakai satu thread.
    let d = unsafe { &mut *(h as *mut Decoder) };
    ret(&env, wire::encode(&d.feed(&bytes[..n])))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_streamFinish(env: JNIEnv, _c: JClass, h: jlong) -> jstring {
    if h == 0 {
        return ret(&env, String::new());
    }
    let d = unsafe { &mut *(h as *mut Decoder) };
    ret(&env, wire::encode(&d.finish()))
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_streamFree(_env: JNIEnv, _c: JClass, h: jlong) {
    if h != 0 {
        drop(unsafe { Box::from_raw(h as *mut Decoder) });
    }
}

/// Hasil: "=<angka>" jika sukses, "!<pesan>" jika galat.
#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_calc(mut env: JNIEnv, _c: JClass, expr: JString) -> jstring {
    let Some(e) = arg(&mut env, &expr) else { return ret(&env, "!input tidak valid".into()) };
    ret(&env, match calc::run(&e) {
        Ok(v) => format!("={v}"),
        Err(m) => format!("!{m}"),
    })
}

#[no_mangle]
pub extern "system" fn Java_com_wtx_aiagent_core_Native_extractError(mut env: JNIEnv, _c: JClass, body: JString) -> jstring {
    let Some(b) = arg(&mut env, &body) else { return ret(&env, String::new()) };
    ret(&env, wire::extract_error(&b))
}
