//! Beginner tutorial completion state.
//!
//! The guide copy and its translations live in the shared Compose string
//! resources. The core only owns the per-data-root marker written after the
//! user finishes or dismisses the guide, so it follows the data directory and
//! survives upgrades.

use std::path::Path;

use crate::Result;

/// Marker file written after the user finishes or dismisses the tutorial.
pub const COMPLETION_FILE: &str = "tutorial.completed";

/// Whether the tutorial has already been finished for this data root.
#[must_use]
pub fn completed(root: &Path) -> bool {
    root.join(COMPLETION_FILE).is_file()
}

/// Persists the tutorial completion marker.
pub fn mark_completed(root: &Path) -> Result<()> {
    crate::util::write_atomic(&root.join(COMPLETION_FILE), b"completed\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn completion_marker_round_trips() {
        let directory = tempfile::tempdir().expect("tempdir");
        assert!(!completed(directory.path()));
        mark_completed(directory.path()).expect("mark");
        assert!(completed(directory.path()));
    }
}
