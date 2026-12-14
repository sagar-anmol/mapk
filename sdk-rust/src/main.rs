//! CLI: mint a signed URL and print it.
//! Secret comes from STREAM_SDK_SECRET (env). Example:
//!   STREAM_SDK_SECRET=… cargo run --release --bin signed-url -- \
//!     --type movie --id 299536 --verify --expand

use signedlink_sdk::{make_signed_url, LinkParams, SdkConfig};

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let mut cfg = match SdkConfig::from_env() {
        Ok(c) => c,
        Err(e) => {
            eprintln!("config error: {e}");
            std::process::exit(2);
        }
    };
    let mut p = LinkParams::default();
    let mut i = 0;
    let mut next = |args: &[String], i: &mut usize| -> String {
        *i += 1;
        args.get(*i).cloned().unwrap_or_default()
    };
    while i < args.len() {
        match args[i].as_str() {
            "--type" => p.media_type = next(&args, &mut i),
            "--id" => p.id = next(&args, &mut i),
            "--op" => p.op = next(&args, &mut i),
            "--season" => p.season = next(&args, &mut i).parse().unwrap_or(1),
            "--episode" => p.episode = next(&args, &mut i).parse().unwrap_or(1),
            "--dub" => p.dub = Some(next(&args, &mut i)),
            "--audio" => p.audio = Some(next(&args, &mut i)),
            "--lang" => p.lang = Some(next(&args, &mut i)),
            "--servers" => p.servers = Some(next(&args, &mut i).split(',').map(|s| s.trim().to_string()).collect()),
            "--providers" => p.providers = Some(next(&args, &mut i).split(',').map(|s| s.trim().to_string()).collect()),
            "--ttl" => p.ttl_sec = next(&args, &mut i).parse().unwrap_or(600),
            "--base" => cfg.base_url = next(&args, &mut i),
            "--kid" => cfg.kid = next(&args, &mut i),
            "--verify" => p.verify = true,
            "--expand" => p.expand = true,
            "--stream" => p.stream = true,
            "--no-subtitles" => p.subtitles = false,
            "--opensubs" => p.opensubs = true,
            "--prefer-alt" => p.prefer_alt = true,
            "--compact" => p.compact = true,
            "--format" => p.format = Some(next(&args, &mut i)),
            other => {
                eprintln!("unknown arg: {other}");
                std::process::exit(2);
            }
        }
        i += 1;
    }
    if p.id.is_empty() {
        eprintln!("usage: signed-url --type movie|tv|anime --id <tmdb-id> [--season N] [--episode N] [--dub hi:0] [--verify] [--expand] [--stream] [--ttl 600]");
        std::process::exit(2);
    }
    match make_signed_url(&cfg, &p) {
        Ok(url) => println!("{url}"),
        Err(e) => {
            eprintln!("error: {e}");
            std::process::exit(1);
        }
    }
}
