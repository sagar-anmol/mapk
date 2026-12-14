//! JNI bridge for the Combined Android SDK.
//!
//! Exports two functions used by `com.combinedsdk.SignedLink`:
//! - `nativeMint(secret, kid, base, jsonParams) -> String?` (v2 signed URL)
//! - `nativeVersion() -> String`
//!
//! All logic lives in the shared `signedlink-sdk` crate; this layer only
//! marshals JNI strings/JSON. Errors return null instead of panicking
//! (the release profile uses panic=abort, so no unwinding across the FFI).

use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use signedlink_sdk::{make_signed_url, LinkParams, SdkConfig};
use std::ptr;

fn jstr(env: &mut JNIEnv, s: &JString) -> String {
    match env.get_string(s) {
        Ok(v) => v.to_str().map(|x| x.to_string()).unwrap_or_default(),
        Err(_) => String::new(),
    }
}

fn to_jstring(env: &mut JNIEnv, value: &str) -> jstring {
    match env.new_string(value) {
        Ok(s) => s.into_raw(),
        Err(_) => ptr::null_mut(),
    }
}

fn params_from_json(json: &str) -> Option<LinkParams> {
    let v: serde_json::Value = serde_json::from_str(json).ok()?;
    let get_str = |k: &str| v.get(k).and_then(|x| x.as_str()).map(|s| s.to_string());
    let get_arr = |k: &str| -> Option<Vec<String>> {
        v.get(k)?.as_array().map(|a| {
            a.iter()
                .filter_map(|x| x.as_str().map(|s| s.to_string()))
                .collect::<Vec<_>>()
        })
    };
    let get_bool = |k: &str, dflt: bool| v.get(k).and_then(|x| x.as_bool()).unwrap_or(dflt);
    let get_i64 = |k: &str, dflt: i64| v.get(k).and_then(|x| x.as_i64()).unwrap_or(dflt);
    Some(LinkParams {
        op: get_str("op").unwrap_or_else(|| "combined".into()),
        media_type: get_str("type").unwrap_or_else(|| "movie".into()),
        id: get_str("id").unwrap_or_default(),
        season: get_i64("s", 1).max(0) as u32,
        episode: get_i64("e", 1).max(0) as u32,
        dub: get_str("dub"),
        audio: get_str("audio"),
        lang: get_str("lang"),
        servers: get_arr("servers"),
        providers: get_arr("providers"),
        verify: get_bool("verify", false),
        expand: get_bool("expand", false),
        stream: get_bool("stream", false),
        subtitles: v.get("subtitles").and_then(|x| x.as_i64()).map(|n| n != 0).unwrap_or(true),
        opensubs: get_bool("opensubs", false),
        prefer_alt: get_bool("preferAlt", false),
        compact: get_bool("compact", false),
        format: get_str("format"),
        ttl_sec: get_i64("ttlSec", 600),
    })
}

#[no_mangle]
pub extern "system" fn Java_com_combinedsdk_SignedLink_nativeMint(
    mut env: JNIEnv,
    _class: JClass,
    secret: JString,
    kid: JString,
    base: JString,
    json: JString,
) -> jstring {
    let secret = jstr(&mut env, &secret);
    let kid = jstr(&mut env, &kid);
    let base = jstr(&mut env, &base);
    let json = jstr(&mut env, &json);
    let params = match params_from_json(&json) {
        Some(p) if !p.id.is_empty() => p,
        _ => return ptr::null_mut(),
    };
    let cfg = SdkConfig::new(secret, kid, base);
    match make_signed_url(&cfg, &params) {
        Ok(url) => to_jstring(&mut env, &url),
        Err(_) => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_combinedsdk_SignedLink_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    to_jstring(&mut env, "0.1.0")
}
