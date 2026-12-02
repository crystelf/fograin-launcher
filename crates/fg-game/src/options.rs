//! Conservative Minecraft options applied on the first Android launch.
//!
//! Mobile GPUs and memory budgets are far below a desktop, so a fresh
//! instance starts with a short render distance and minimal particles. The
//! values are written once per instance and recorded with a marker file: after
//! that the in-game options screen is authoritative, and a user who raises the
//! render distance keeps that choice across launches.
//!
//! Only the keys listed in [`ANDROID_GAME_DEFAULTS`] are touched. Everything
//! else in `options.txt` (key bindings, GUI scale, language, volume, …) is
//! preserved byte for byte.

use std::path::{Path, PathBuf};

use fg_core::Result;
use tracing::warn;

use crate::layout::write_atomic;

/// Marker written after the defaults were applied.
pub const ANDROID_DEFAULTS_MARKER: &str = ".fograin-android-defaults-v1";

/// Keys set on the first Android launch, in write order.
///
/// `graphicsMode:0` is "fast" and `particles:2` is "minimal"; together with the
/// short view distance they keep the first world load light. The frame rate is
/// deliberately not capped: the display's refresh rate is the limit.
pub const ANDROID_GAME_DEFAULTS: [(&str, &str); 4] = [
    ("renderDistance", "3"),
    ("simulationDistance", "5"),
    ("graphicsMode", "0"),
    ("particles", "2"),
];

/// Marker path for an instance game directory.
#[must_use]
pub fn android_defaults_marker(game_dir: &Path) -> PathBuf {
    game_dir.join(ANDROID_DEFAULTS_MARKER)
}

/// `options.txt` path for an instance game directory.
#[must_use]
pub fn options_path(game_dir: &Path) -> PathBuf {
    game_dir.join("options.txt")
}

/// Applies the Android defaults once.
///
/// Returns `true` when `options.txt` was rewritten, `false` when the marker
/// already recorded an earlier application or the directory does not exist.
/// I/O failures are returned so the caller can log them without aborting a
/// launch; a missing default is never fatal.
pub fn apply_android_defaults(game_dir: &Path) -> Result<bool> {
    if !game_dir.is_dir() {
        // The instance directory is created by the installer; a plan built
        // against a half-created instance still needs a readable game dir.
        return Ok(false);
    }
    let marker = android_defaults_marker(game_dir);
    if marker.is_file() {
        return Ok(false);
    }
    let path = options_path(game_dir);
    let original = match std::fs::read(&path) {
        Ok(bytes) => String::from_utf8_lossy(&bytes).into_owned(),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => String::new(),
        Err(error) => return Err(io_error("error.io.read", &path, &error)),
    };
    let merged = merge_options(&original);
    write_atomic(&path, merged.as_bytes())?;
    write_atomic(&marker, b"1\n")?;
    Ok(true)
}

/// Merges the defaults into the option text, preserving every other line.
fn merge_options(text: &str) -> String {
    let mut lines: Vec<String> = text.lines().map(str::to_string).collect();
    let mut applied = Vec::with_capacity(ANDROID_GAME_DEFAULTS.len());
    for (key, value) in ANDROID_GAME_DEFAULTS {
        let replaced = lines.iter_mut().find_map(|line| {
            let (line_key, _) = line.split_once(':')?;
            if line_key != key {
                return None;
            }
            Some(std::mem::replace(line, format!("{key}:{value}")))
        });
        if replaced.is_none() {
            applied.push(format!("{key}:{value}"));
        }
    }
    lines.extend(applied);
    let mut merged = lines.join("\n");
    merged.push('\n');
    merged
}

fn io_error(message_key: &str, path: &Path, error: &std::io::Error) -> fg_core::Error {
    fg_core::Error::with_detail(
        fg_core::ErrorKind::Io,
        message_key,
        format!("{}: {error}", path.display()),
    )
}

/// Applies the defaults for an Android plan, logging failures instead of
/// failing the launch.
pub(crate) fn apply_android_defaults_for_launch(game_dir: &Path) {
    match apply_android_defaults(game_dir) {
        Ok(true) => {
            tracing::debug!(path = %game_dir.display(), "applied Android game defaults");
        }
        Ok(false) => {}
        Err(error) => warn!(
            path = %game_dir.display(),
            "could not apply Android game defaults: {error}"
        ),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tempdir() -> tempfile::TempDir {
        tempfile::tempdir().expect("tempdir")
    }

    #[test]
    fn writes_defaults_when_options_do_not_exist() {
        let directory = tempdir();
        let game_dir = directory.path().join("game");
        std::fs::create_dir_all(&game_dir).expect("game dir");

        assert!(apply_android_defaults(&game_dir).expect("apply"));

        let text = std::fs::read_to_string(options_path(&game_dir)).expect("options");
        for (key, value) in ANDROID_GAME_DEFAULTS {
            assert!(text.contains(&format!("{key}:{value}\n")), "{key} missing");
        }
        assert!(android_defaults_marker(&game_dir).is_file());
    }

    #[test]
    fn preserves_unrelated_options_and_order() {
        let directory = tempdir();
        let game_dir = directory.path().join("game");
        std::fs::create_dir_all(&game_dir).expect("game dir");
        let original = "version:3465\nfov:0.5\nrenderDistance:12\nlang:zh_cn\n";
        std::fs::write(options_path(&game_dir), original).expect("write");

        assert!(apply_android_defaults(&game_dir).expect("apply"));

        let text = std::fs::read_to_string(options_path(&game_dir)).expect("options");
        let lines: Vec<&str> = text.lines().collect();
        assert_eq!(lines[0], "version:3465");
        assert_eq!(lines[1], "fov:0.5");
        assert_eq!(lines[2], "renderDistance:3");
        assert_eq!(lines[3], "lang:zh_cn");
        assert!(lines.contains(&"simulationDistance:5"));
        assert!(lines.contains(&"graphicsMode:0"));
        assert!(lines.contains(&"particles:2"));
    }

    #[test]
    fn applies_only_once_and_respects_later_edits() {
        let directory = tempdir();
        let game_dir = directory.path().join("game");
        std::fs::create_dir_all(&game_dir).expect("game dir");

        assert!(apply_android_defaults(&game_dir).expect("first"));
        let edited = "renderDistance:8\nsimulationDistance:8\ngraphicsMode:1\nparticles:0\n";
        std::fs::write(options_path(&game_dir), edited).expect("edit");

        assert!(!apply_android_defaults(&game_dir).expect("second"));
        let text = std::fs::read_to_string(options_path(&game_dir)).expect("options");
        assert_eq!(text, edited);
    }

    #[test]
    fn missing_game_directory_is_not_an_error() {
        let directory = tempdir();
        assert!(!apply_android_defaults(&directory.path().join("absent")).expect("apply"));
    }

    #[test]
    fn keeps_duplicate_lines_stable() {
        let merged = merge_options("renderDistance:12\nrenderDistance:12\n");
        assert_eq!(
            merged,
            "renderDistance:3\nrenderDistance:12\nsimulationDistance:5\ngraphicsMode:0\nparticles:2\n"
        );
    }
}
