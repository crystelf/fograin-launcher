//! Build wiring for the Windows portable launcher.
//!
//! `scripts/package-windows-portable.sh` compresses the finished jpackage app
//! image and points `FOGRAIN_PORTABLE_PAYLOAD` at it. Embedding that archive is
//! what makes the download a single `.exe`; a normal workspace build gets an
//! empty placeholder so `cargo test` and clippy stay usable without packaging.

use std::{
    env, fs,
    path::{Path, PathBuf},
};

fn main() {
    println!("cargo:rerun-if-env-changed=FOGRAIN_PORTABLE_PAYLOAD");

    let out_dir = PathBuf::from(env::var_os("OUT_DIR").expect("OUT_DIR is always set by Cargo"));
    let payload = out_dir.join("payload.zip");
    match env::var_os("FOGRAIN_PORTABLE_PAYLOAD") {
        Some(value) if !value.is_empty() => copy_payload(Path::new(&value), &payload),
        _ => fs::write(&payload, []).expect("failed to write the empty payload placeholder"),
    }

    #[cfg(windows)]
    embed_windows_resources();
}

fn copy_payload(source: &Path, destination: &Path) {
    fs::copy(source, destination).unwrap_or_else(|error| {
        panic!(
            "failed to copy {} to {}: {error}",
            source.display(),
            destination.display()
        );
    });
    let length = fs::metadata(destination)
        .map(|meta| meta.len())
        .unwrap_or(0);
    if length == 0 {
        panic!("portable payload {} is empty", source.display());
    }
}

/// Gives Explorer the launcher icon and version properties instead of a
/// generic Rust binary. A missing resource compiler only drops the icon; it
/// must not turn a packaging build into a hard failure.
#[cfg(windows)]
fn embed_windows_resources() {
    let icon =
        Path::new(env!("CARGO_MANIFEST_DIR")).join("../../apps/compose/desktop/icons/icon.ico");
    let version = env!("CARGO_PKG_VERSION");
    // VERSIONINFO wants four numbers; `0.3.0-rc.1` is not valid there.
    let numeric = version.split(['-', '+']).next().unwrap_or(version);

    let mut resource = winresource::WindowsResource::new();
    if icon.is_file() {
        resource.set_icon(icon.to_str().expect("the icon path is valid UTF-8"));
    }
    resource.set("FileDescription", "Fograin Launcher Portable");
    resource.set("ProductName", "Fograin Launcher");
    resource.set("OriginalFilename", "fograin-portable.exe");
    resource.set("ProductVersion", numeric);
    resource.set("FileVersion", numeric);
    if let Err(error) = resource.compile() {
        println!("cargo:warning=Windows resources were not embedded: {error}");
    }
}
