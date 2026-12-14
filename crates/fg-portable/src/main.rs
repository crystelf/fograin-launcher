//! Single-file portable Windows launcher.
//!
//! `scripts/package-windows-portable.sh` embeds the finished jpackage app
//! image (a zip produced by `:desktop:createDistributable`) into this binary.
//! On first launch it extracts the image once, next to the executable when that
//! directory is writable and under `%LOCALAPPDATA%` otherwise, then starts
//! `Fograin.exe`. Later launches reuse the cached extraction, so the artifact
//! needs no installer and leaves no registry entry behind.

#![cfg_attr(all(windows, not(test)), windows_subsystem = "windows")]

use std::{
    env, fs,
    io::{Cursor, ErrorKind},
    path::{Path, PathBuf},
    process::Command,
};

/// The app image, embedded by `build.rs`; empty in ordinary workspace builds.
const PAYLOAD: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/payload.zip"));
/// Directory name of the app image inside the payload archive.
const APP_DIRECTORY: &str = "Fograin";
const APP_EXECUTABLE: &str = "Fograin.exe";

type Result<T> = std::result::Result<T, Box<dyn std::error::Error>>;

fn main() {
    if let Err(error) = run() {
        show_error(&format!("无法启动雾雨启动器。\n\n{error}"));
        std::process::exit(1);
    }
}

fn run() -> Result<()> {
    if PAYLOAD.is_empty() {
        return fail(
            ErrorKind::InvalidData,
            "便携版载荷缺失，请用 scripts/package-windows-portable.sh 重新构建。",
        );
    }

    let cache = cache_root()?;
    let app_home = cache.join(format!("Fograin-portable-{}", env!("CARGO_PKG_VERSION")));
    let executable = ensure_extracted(PAYLOAD, &app_home)?;

    let mut command = Command::new(&executable);
    command.args(env::args_os().skip(1));
    command.current_dir(&app_home);
    // The launcher is a GUI process, but an inherited console must not flash
    // when the child starts from Explorer.
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        command.creation_flags(CREATE_NO_WINDOW);
    }
    command.spawn()?;
    Ok(())
}

/// Cache root: beside the downloaded `.exe` for a green build, otherwise the
/// per-user local app data directory.
fn cache_root() -> Result<PathBuf> {
    let executable = env::current_exe()?;
    let beside = executable
        .parent()
        .ok_or_else(|| std::io::Error::new(ErrorKind::NotFound, "executable has no directory"))?;
    if is_writable(beside) {
        return Ok(beside.to_path_buf());
    }
    let local = dirs::data_local_dir().ok_or_else(|| {
        std::io::Error::new(
            ErrorKind::NotFound,
            "no local application data directory is available",
        )
    })?;
    Ok(local.join("Fograin").join("portable"))
}

fn is_writable(directory: &Path) -> bool {
    let probe = directory.join(format!(".fograin-write-{}", std::process::id()));
    match fs::write(&probe, []) {
        Ok(()) => {
            let _ = fs::remove_file(probe);
            true
        }
        Err(_) => false,
    }
}

/// Extracts the app image into `app_home` unless a complete copy is already
/// there. The image is unpacked into a sibling staging directory and renamed
/// into place, so an interrupted first launch never leaves a half-valid app.
fn ensure_extracted(payload: &[u8], app_home: &Path) -> Result<PathBuf> {
    // The version directory *is* the unpacked app image: `Fograin.exe`, `app`
    // and `runtime` live directly under it, like a jpackage app image.
    let executable = app_home.join(APP_EXECUTABLE);
    if executable.is_file() {
        return Ok(executable);
    }

    let parent = app_home.parent().ok_or_else(|| {
        std::io::Error::new(
            ErrorKind::InvalidInput,
            "portable cache has no parent directory",
        )
    })?;
    fs::create_dir_all(parent)?;
    // A directory without the launcher cannot be used. Renames are atomic, so
    // this is a leftover from a manual deletion or a previous failed build.
    if app_home.is_dir() && !app_home.join(APP_EXECUTABLE).is_file() {
        fs::remove_dir_all(app_home)?;
    } else if app_home.is_file() {
        fs::remove_file(app_home)?;
    }

    let staging = parent.join(format!(
        ".fograin-staging-{}-{}",
        std::process::id(),
        std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map_or(0, |elapsed| elapsed.as_millis())
    ));
    if staging.exists() {
        fs::remove_dir_all(&staging)?;
    }
    extract(payload, &staging)?;

    let extracted = staging.join(APP_DIRECTORY);
    if !extracted.join(APP_EXECUTABLE).is_file() {
        let _ = fs::remove_dir_all(&staging);
        return fail(
            ErrorKind::InvalidData,
            "the portable payload does not contain Fograin/Fograin.exe",
        );
    }

    let renamed = fs::rename(&extracted, app_home);
    let cache_ready = executable.is_file();
    let _ = fs::remove_dir_all(&staging);
    if let Err(error) = renamed {
        // A concurrent first launch may have won the rename; the cache check
        // below then makes this a success instead of an error.
        if !cache_ready {
            return Err(error.into());
        }
    }
    if !cache_ready {
        return fail(
            ErrorKind::InvalidData,
            "the portable payload was extracted but Fograin.exe is missing",
        );
    }
    Ok(executable)
}

/// Unpacks the zip, rejecting entries that would escape `destination`.
fn extract(payload: &[u8], destination: &Path) -> Result<()> {
    fs::create_dir_all(destination)?;
    let mut archive = zip::ZipArchive::new(Cursor::new(payload))?;
    for index in 0..archive.len() {
        let mut entry = archive.by_index(index)?;
        let Some(relative) = entry.enclosed_name() else {
            continue;
        };
        let path = destination.join(relative);
        if entry.is_dir() {
            fs::create_dir_all(&path)?;
        } else {
            if let Some(parent) = path.parent() {
                fs::create_dir_all(parent)?;
            }
            let mut file = fs::File::create(&path)?;
            std::io::copy(&mut entry, &mut file)?;
        }
    }
    Ok(())
}

fn fail<T>(kind: ErrorKind, message: impl Into<String>) -> Result<T> {
    Err(std::io::Error::new(kind, message.into()).into())
}

/// Reports a startup failure without a console, since the binary is linked as
/// a GUI application.
fn show_error(message: &str) {
    #[cfg(windows)]
    {
        use std::{ffi::OsStr, iter, os::windows::ffi::OsStrExt};
        let text: Vec<u16> = OsStr::new(message)
            .encode_wide()
            .chain(iter::once(0))
            .collect();
        let title: Vec<u16> = OsStr::new("Fograin Launcher")
            .encode_wide()
            .chain(iter::once(0))
            .collect();
        // SAFETY: both strings are NUL-terminated and outlive the call.
        unsafe {
            MessageBoxW(std::ptr::null_mut(), text.as_ptr(), title.as_ptr(), 0x10);
        }
    }
    #[cfg(not(windows))]
    {
        eprintln!("{message}");
    }
}

#[cfg(windows)]
#[link(name = "user32")]
unsafe extern "system" {
    fn MessageBoxW(
        window: *mut core::ffi::c_void,
        text: *const u16,
        caption: *const u16,
        icon: u32,
    ) -> i32;
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Write as _;
    use zip::write::SimpleFileOptions;

    fn payload(entries: &[(&str, &[u8])]) -> Vec<u8> {
        let mut writer = zip::ZipWriter::new(Cursor::new(Vec::new()));
        for (name, contents) in entries {
            writer
                .start_file(*name, SimpleFileOptions::default())
                .expect("start a zip entry");
            writer.write_all(contents).expect("write a zip entry");
        }
        writer.finish().expect("finish the zip").into_inner()
    }

    #[test]
    fn extracts_the_app_image() {
        let directory = tempfile::tempdir().expect("temp dir");
        let payload = payload(&[
            ("Fograin/Fograin.exe", b"stub"),
            ("Fograin/runtime/bin/java.exe", b"jvm"),
        ]);
        extract(&payload, directory.path()).expect("extract");
        assert_eq!(
            fs::read(directory.path().join("Fograin/Fograin.exe")).expect("read the launcher"),
            b"stub"
        );
        assert!(
            directory
                .path()
                .join("Fograin/runtime/bin/java.exe")
                .is_file()
        );
    }

    #[test]
    fn ignores_entries_outside_the_archive() {
        let directory = tempfile::tempdir().expect("temp dir");
        let payload = payload(&[("../escape.txt", b"nope")]);
        extract(&payload, directory.path()).expect("extract");
        assert!(
            !directory
                .path()
                .parent()
                .unwrap()
                .join("escape.txt")
                .exists()
        );
    }

    #[test]
    fn reuses_a_complete_extraction() {
        let directory = tempfile::tempdir().expect("temp dir");
        let payload = payload(&[("Fograin/Fograin.exe", b"stub")]);
        let app_home = directory.path().join("Fograin-portable-0.0.0");
        let first = ensure_extracted(&payload, &app_home).expect("first extraction");
        assert!(first.is_file());
        // An empty payload proves the early return: extracting again would fail.
        let second = ensure_extracted(&[], &app_home).expect("cached extraction");
        assert_eq!(first, second);
    }
}
