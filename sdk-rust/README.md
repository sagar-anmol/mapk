# signedlink-sdk (Rust)

Rust SDK that mints the same v2 capability URLs the Worker accepts:

```
/r/v2.<kid>.<exp>.<nonce>.<dummyKey>.<sig>.<cipher>
```

- `<cipher>` = base64url(IV || AES-256-GCM(payload)); key = SHA-256(`{secret}:enc:{kid}`).
- `<sig>` = first 16 bytes of HMAC-SHA256(secret, the whole link string up to the cipher).
- `kid`/`exp`/`nonce` plaintext segments are cross-checked against the encrypted payload; long-lived replay is harmless because `exp` is enforced server-side.
- Legacy single-segment tokens (v1) still decrypt in the Worker.

## Build / use

```bash
export STREAM_SDK_SECRET='…'          # inject at runtime (env, keychain, TPM) — never hardcode/commit
export STREAM_SDK_KID=k1               # optional
export STREAM_SDK_BASE=https://cdnbunny.247kimo.eu.org

cargo test
cargo run --release --bin signed-url -- --type movie --id 299536 --verify --expand
cargo run --example player -- "$(cargo run -q --bin signed-url -- --type movie --id 299536)" "https://bingr.st/watch/movie/299536"
```

Library use: `SdkConfig::from_env()`, `LinkParams { media_type, id, season, episode, dub, verify, expand, stream, subtitles, ttl_sec, .. }`, `make_signed_url(&cfg, &params)`, `decode_signed_url(&cfg, &url)` (verification/diagnostics).

## Hardening notes (honest threat model)

- The release profile enables LTO, single codegen unit, symbol stripping, and `panic=abort`. Optional extras: `cargo strip`, LLVM obfuscation passes (e.g. obfuscator-llvm / OLLVM-style), or commercial protectors (VMProtect/Themida). All of these **raise reverse-engineering cost; none make client code unbreakable**. A determined analyst with the binary + time can extract embedded secrets — treat client-side secrecy as obscurity, and rely on: short TTLs (default 10 min), per-client `kid`s (drop a kid to revoke), and server-side entitlement checks.
- For real key protection use OS-backed storage so the secret never sits in plaintext config: Windows CNG/TPM, macOS Keychain/Secure Enclave, Android Keystore/StrongBox, Linux TPM2/kernel keyring. The SDK accepts the secret via `SdkConfig` so the host app can unwrap it from the platform store at runtime.
- **TEE / confidential computing** protects the *server* side (extractor + secrets from the hosting operator) via remote attestation (Intel SGX/TDX, AMD SEV-SNP, ARM CCA confidential VMs). End-user devices generally have no usable TEE for arbitrary code, so client TEE is not a substitute for the above. If the threat model includes a hostile VPS operator, run the extractor in a confidential VM and attest it to the Worker before releasing secrets.

## Player choice

| Option | Verdict |
|---|---|
| **mpv / libmpv** | **Recommended for desktop embedding.** Stable C API, actively maintained, first-class HLS rendition handling, header controls (`http-header-fields`), JSON IPC / scripting. `examples/player.rs` launches system mpv; swap for libmpv FFI in a GUI app. |
| VLC / libVLC | capable codecs, but a heavy Qt-centric stack; embedding and forking are much more expensive than mpv for marginal gain. Avoid unless you specifically need VLC's device/DVD features. |
| ExoPlayer (Android) / AVPlayer (Apple) | Best on mobile — platform-native, hardware decoding, proper DRM/HLS support. |
| hls.js (web) | Best in-browser; pair with dash.js if DASH sources appear. |

B1 HLS links require the watch-page `Referer` header (see `playableWithHeaders` in combined responses); A1 MP4 links play directly. Some segment hosts disguise TS payloads (e.g. PNG-wrapped) — browser HLS players in the B1 web player unwrap these; a native mpv/libmpv player may need the segments pre-unwrapped by the extractor or `-extension_picky 0`-equivalent handling.
