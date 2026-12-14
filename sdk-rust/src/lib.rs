//! Signed-link SDK (Rust).
//!
//! Mints the same v2 capability URLs the Worker accepts:
//!   /r/v2.<kid>.<exp>.<nonce>.<dummyKey>.<sig>.<cipher>
//! where <cipher> is base64url(iv || AES-256-GCM(payload)) under a key
//! derived as SHA-256("{secret}:enc:{kid}"), and <sig> is the first 16 bytes
//! of HMAC-SHA256(secret, "v2.<kid>.<exp>.<nonce>.<dummyKey>.<cipher>"),
//! base64url-encoded. The plaintext segments (kid/exp/nonce) are
//! cross-checked against the encrypted payload on decode.
//!
//! The secret is NEVER compiled in by default: it is loaded from the
//! environment (`STREAM_SDK_SECRET`) or injected by the host app — ideally
//! from OS-backed storage (TPM-backed key, macOS Keychain/Secure Enclave,
//! Android Keystore, Windows CNG) so it never sits in plaintext config.

use aes_gcm::aead::{Aead, KeyInit, Payload};
use aes_gcm::{Aes256Gcm, Key, Nonce};
use base64::{engine::general_purpose::URL_SAFE_NO_PAD, Engine as _};
use hmac::{Hmac, Mac};
use rand::RngCore;
use serde_json::{Map, Value};
use sha2::{Digest, Sha256};
use std::time::{SystemTime, UNIX_EPOCH};

pub type Result<T> = std::result::Result<T, String>;

const DEFAULT_BASE: &str = "https://cdnbunny.247kimo.eu.org";

#[derive(Debug, Clone)]
pub struct SdkConfig {
    pub secret: String,
    pub kid: String,
    pub base_url: String,
}

impl SdkConfig {
    pub fn new(secret: impl Into<String>, kid: impl Into<String>, base_url: impl Into<String>) -> Self {
        Self {
            secret: secret.into(),
            kid: kid.into(),
            base_url: base_url.into(),
        }
    }

    /// Load from environment: STREAM_SDK_SECRET (required),
    /// STREAM_SDK_KID (default "k1"), STREAM_SDK_BASE (default production base).
    pub fn from_env() -> Result<Self> {
        let secret = std::env::var("STREAM_SDK_SECRET")
            .map_err(|_| "STREAM_SDK_SECRET is not set (inject the secret from env/keystore, never hardcode it)".to_string())?;
        if secret.is_empty() {
            return Err("STREAM_SDK_SECRET is empty".into());
        }
        Ok(Self {
            secret,
            kid: std::env::var("STREAM_SDK_KID").unwrap_or_else(|_| "k1".into()),
            base_url: std::env::var("STREAM_SDK_BASE").unwrap_or_else(|_| DEFAULT_BASE.into()),
        })
    }
}

#[derive(Debug, Clone)]
pub struct LinkParams {
    pub op: String, // combined | zxc | bingr
    pub media_type: String, // movie | tv | anime
    pub id: String,
    pub season: u32,
    pub episode: u32,
    pub dub: Option<String>,
    pub audio: Option<String>,
    pub lang: Option<String>,
    pub servers: Option<Vec<String>>,
    pub providers: Option<Vec<String>>,
    pub verify: bool,
    pub expand: bool,
    pub stream: bool,
    pub subtitles: bool,
    pub opensubs: bool,
    pub prefer_alt: bool,
    pub compact: bool,
    pub format: Option<String>,
    pub ttl_sec: i64,
}

impl Default for LinkParams {
    fn default() -> Self {
        Self {
            op: "combined".into(),
            media_type: "movie".into(),
            id: String::new(),
            season: 1,
            episode: 1,
            dub: None,
            audio: None,
            lang: None,
            servers: None,
            providers: None,
            verify: false,
            expand: false,
            stream: false,
            subtitles: true,
            opensubs: false,
            prefer_alt: false,
            compact: false,
            format: None,
            ttl_sec: 600,
        }
    }
}

fn b64(bytes: &[u8]) -> String {
    URL_SAFE_NO_PAD.encode(bytes)
}

fn random_bytes(n: usize) -> Vec<u8> {
    let mut buf = vec![0u8; n];
    rand::thread_rng().fill_bytes(&mut buf);
    buf
}

fn enc_key(secret: &str, kid: &str) -> [u8; 32] {
    let mut h = Sha256::new();
    h.update(format!("{secret}:enc:{kid}").as_bytes());
    h.finalize().into()
}

fn sign(secret: &str, msg: &str) -> [u8; 16] {
    let mut mac = <Hmac<Sha256> as Mac>::new_from_slice(secret.as_bytes()).expect("hmac key");
    mac.update(msg.as_bytes());
    let out = mac.finalize().into_bytes();
    let mut sig = [0u8; 16];
    sig.copy_from_slice(&out[..16]);
    sig
}

fn now_unix() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs() as i64).unwrap_or(0)
}

/// Mint a v2 signed URL for the given request parameters.
pub fn make_signed_url(cfg: &SdkConfig, p: &LinkParams) -> Result<String> {
    if p.id.trim().is_empty() {
        return Err("id is required".into());
    }
    let exp = now_unix() + p.ttl_sec;
    let nonce = b64(&random_bytes(12));
    let dummy_key = b64(&random_bytes(18));

    let mut m = Map::new();
    m.insert("v".into(), Value::from(1));
    m.insert("kid".into(), Value::from(cfg.kid.clone()));
    m.insert("op".into(), Value::from(p.op.clone()));
    m.insert("type".into(), Value::from(p.media_type.clone()));
    m.insert("id".into(), Value::from(p.id.clone()));
    m.insert("s".into(), Value::from(p.season));
    m.insert("e".into(), Value::from(p.episode));
    m.insert("exp".into(), Value::from(exp));
    m.insert("nce".into(), Value::from(nonce.clone()));
    if let Some(v) = &p.dub { m.insert("dub".into(), Value::from(v.clone())); }
    if let Some(v) = &p.audio { m.insert("audio".into(), Value::from(v.clone())); }
    if let Some(v) = &p.lang { m.insert("lang".into(), Value::from(v.clone())); }
    if let Some(v) = &p.servers { m.insert("servers".into(), serde_json::to_value(v).map_err(|e| e.to_string())?); }
    if let Some(v) = &p.providers { m.insert("providers".into(), serde_json::to_value(v).map_err(|e| e.to_string())?); }
    if p.verify { m.insert("verify".into(), Value::from(1)); }
    if p.expand { m.insert("expand".into(), Value::from(1)); }
    if p.stream { m.insert("stream".into(), Value::from(1)); }
    if !p.subtitles { m.insert("subtitles".into(), Value::from(0)); }
    if p.opensubs { m.insert("opensubs".into(), Value::from(1)); }
    if p.prefer_alt { m.insert("preferAlt".into(), Value::from(1)); }
    if p.compact { m.insert("compact".into(), Value::from(1)); }
    if let Some(v) = &p.format { m.insert("format".into(), Value::from(v.clone())); }
    let payload_json = Value::Object(m).to_string();

    let key_bytes = enc_key(&cfg.secret, &cfg.kid);
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key_bytes));
    let iv = random_bytes(12);
    let ct = cipher
        .encrypt(Nonce::from_slice(&iv), Payload::from(payload_json.as_bytes()))
        .map_err(|e| format!("encrypt failed: {e}"))?;
    let mut blob = iv;
    blob.extend_from_slice(&ct);
    let cipher_b64 = b64(&blob);

    let signed_msg = format!("v2.{}.{}.{}.{}.{}", cfg.kid, exp, nonce, dummy_key, cipher_b64);
    let sig = b64(&sign(&cfg.secret, &signed_msg));
    Ok(format!(
        "{}/r/v2.{}.{}.{}.{}.{}.{}",
        cfg.base_url.trim_end_matches('/'),
        cfg.kid, exp, nonce, dummy_key, sig, cipher_b64
    ))
}

/// Extract the token part from a signed URL (or accept a bare token).
pub fn token_of(url_or_token: &str) -> &str {
    match url_or_token.find("/r/") {
        Some(i) => &url_or_token[i + 3..],
        None => url_or_token.trim(),
    }
}

/// Verify + decrypt a v2 link produced by this SDK (or the JS SDK / Worker
/// format). Returns the payload JSON. Intended for tests and client-side
/// diagnostics; production verification happens in the Worker.
pub fn decode_signed_url(cfg: &SdkConfig, url_or_token: &str) -> Result<Value> {
    let token = token_of(url_or_token);
    let parts: Vec<&str> = token.split('.').collect();
    if parts.len() != 7 || parts[0] != "v2" {
        return Err("not a v2 token".into());
    }
    let (_, kid, exp_str, nonce, dummy_key, sig_b64, cipher_b64) = (
        parts[0], parts[1], parts[2], parts[3], parts[4], parts[5], parts[6],
    );
    if kid != cfg.kid {
        return Err("kid mismatch".into());
    }
    let expected_sig = b64(&sign(&cfg.secret, &format!("v2.{kid}.{exp_str}.{nonce}.{dummy_key}.{cipher_b64}")));
    if expected_sig != sig_b64 {
        return Err("bad signature".into());
    }
    let raw = URL_SAFE_NO_PAD.decode(cipher_b64).map_err(|e| e.to_string())?;
    if raw.len() < 13 {
        return Err("ciphertext too short".into());
    }
    let key_bytes = enc_key(&cfg.secret, &cfg.kid);
    let cipher = Aes256Gcm::new(Key::<Aes256Gcm>::from_slice(&key_bytes));
    let plain = cipher
        .decrypt(Nonce::from_slice(&raw[..12]), Payload::from(&raw[12..]))
        .map_err(|e| format!("decrypt failed: {e}"))?;
    let payload: Value = serde_json::from_slice(&plain).map_err(|e| e.to_string())?;
    if payload.get("kid").and_then(|v| v.as_str()) != Some(kid)
        || payload.get("nce").and_then(|v| v.as_str()) != Some(nonce)
        || payload.get("exp").and_then(|v| v.as_i64()).map(|e| e.to_string()) != Some(exp_str.to_string())
    {
        return Err("segment/payload mismatch".into());
    }
    let exp = payload.get("exp").and_then(|v| v.as_i64()).unwrap_or(0);
    if exp < now_unix() {
        return Err("link expired".into());
    }
    Ok(payload)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn test_cfg() -> SdkConfig {
        SdkConfig::new("test-secret-do-not-use-in-prod-0123456789abcdef", "k1", "https://worker.invalid")
    }

    fn sample() -> LinkParams {
        LinkParams {
            media_type: "movie".into(),
            id: "299536".into(),
            verify: true,
            expand: true,
            ..Default::default()
        }
    }

    #[test]
    fn roundtrip_v2() {
        let cfg = test_cfg();
        let url = make_signed_url(&cfg, &sample()).unwrap();
        assert!(url.contains("/r/v2.k1."));
        let payload = decode_signed_url(&cfg, &url).unwrap();
        assert_eq!(payload["id"], "299536");
        assert_eq!(payload["type"], "movie");
        assert_eq!(payload["verify"], 1);
    }

    #[test]
    fn urls_are_random_per_call() {
        let cfg = test_cfg();
        let a = make_signed_url(&cfg, &sample()).unwrap();
        let b = make_signed_url(&cfg, &sample()).unwrap();
        assert_ne!(a, b);
        assert_eq!(a.len(), b.len());
    }

    #[test]
    fn tampered_dummy_key_fails() {
        let cfg = test_cfg();
        let url = make_signed_url(&cfg, &sample()).unwrap();
        let mut parts: Vec<String> = url.split("/r/").nth(1).unwrap().split('.').map(|s| s.to_string()).collect();
        let first = parts[4].chars().next().unwrap();
        parts[4] = format!("{}{}", if first == 'A' { 'B' } else { 'A' }, &parts[4][1..]);
        let tampered = format!("https://worker.invalid/r/{}", parts.join("."));
        assert!(decode_signed_url(&cfg, &tampered).is_err());
    }

    #[test]
    fn expired_link_fails() {
        let cfg = test_cfg();
        let mut p = sample();
        p.ttl_sec = -10;
        let url = make_signed_url(&cfg, &p).unwrap();
        assert!(decode_signed_url(&cfg, &url).is_err());
    }
}
