//! Minimal player launcher using mpv (external process + JSON-friendly flags).
//!
//! Why mpv and not a VLC fork: libmpv is designed for embedding (stable C API,
//! actively maintained, small footprint, excellent HLS rendition handling and
//! header controls), whereas libVLC is a large Qt-centric stack that is far
//! heavier to embed and slower to build/modify. For mobile, prefer the
//! platform players (ExoPlayer on Android, AVPlayer on Apple platforms);
//! for the web, hls.js. This example shells out to a system `mpv` binary —
//! swap the spawn for a libmpv FFI binding when embedding in a GUI.
//!
//! Usage:
//!   cargo run --example player -- <signed-url> [referer]
//! The referer (when needed, e.g. b1 links) comes from the combined JSON:
//! `playableWithHeaders[].headers.referer` or a source's `headers.referer`.

use std::process::{Command, Stdio};

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    if args.is_empty() {
        eprintln!("usage: player <signed-url> [referer]");
        std::process::exit(2);
    }
    let url = &args[0];
    let mut cmd = Command::new("mpv");
    cmd.arg("--really-quiet") // keep stdout clean; remove for logs
        .arg(format!("--title={}", "Combined Stream"))
        .arg("--hwdec=auto-safe");
    if let Some(referer) = args.get(1) {
        cmd.arg(format!("--http-header-fields=Referer: {referer}"));
    }
    cmd.arg(url).stdin(Stdio::inherit()).stdout(Stdio::inherit()).stderr(Stdio::inherit());
    match cmd.status() {
        Ok(status) => std::process::exit(status.code().unwrap_or(1)),
        Err(e) => {
            eprintln!("failed to launch mpv (is it installed?): {e}");
            std::process::exit(1);
        }
    }
}
