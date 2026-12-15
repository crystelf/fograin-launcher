//! Android runtime packs (M1): index, download, verification and extraction.
//!
//! Android has no desktop `bin/java`; the embedded runtime is a directory that
//! contains `release`, `lib/server/libjvm.so` and (usually) `lib/libjli.so`.
//! This module installs such a directory from a versioned, SHA-256-pinned zip
//! into `<root>/runtimes/<id>/` and writes a marker the scanner and settings
//! page read.
//!
//! The index URL is configuration, not a constant: the runtime vendor is still
//! an open project decision (§11.1 of the plan), and hard-coding a download URL
//! in the core would make every deployment depend on one host.
//!
//! Installs are resumable and atomic: the archive is cached, extracted into a
//! staging directory, validated, marked, and only then renamed into place, so
//! an interrupted download never leaves a directory the scanner treats as a
//! runtime.

use std::{
    fs,
    io::Write as _,
    path::{Component, Path, PathBuf},
    sync::Arc,
};

use fg_core::{DownloadSource, Error, ErrorKind, Result, now_ms, write_atomic};
use fg_net::{Candidate, DownloadCtx, DownloadRequest, Downloader, MirrorTable, Priority, Region};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::managed::validate_runtime_id;
use crate::runtime::{
    JavaArch, Release, android_jli_library, android_jvm_library, detect_binary_arch,
};

/// Index schema understood by this build.
pub const ANDROID_PACK_INDEX_SCHEMA: u32 = 1;
/// Marker written into an installed pack.
pub const ANDROID_PACK_MARKER: &str = "fograin-android-pack.json";
/// Marker schema; bump together with the struct.
pub const ANDROID_PACK_MARKER_SCHEMA: u32 = 1;

/// One downloadable Android runtime index.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AndroidPackIndex {
    pub schema: u32,
    #[serde(default)]
    pub packs: Vec<AndroidPack>,
}

/// One runtime pack.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AndroidPack {
    /// Safe directory name under `<root>/runtimes`.
    pub id: String,
    /// Java major version the pack provides.
    pub major: u32,
    /// Device ABI (`arm64`, `x86_64`).
    pub arch: JavaArch,
    /// OpenJDK build version, e.g. `17.0.12+7`.
    pub version: String,
    pub url: String,
    /// Lower-case or upper-case hex; compared case-insensitively.
    pub sha256: String,
    /// Archive size for progress; `0` means unknown.
    #[serde(default)]
    pub size: u64,
    /// Relative runtime home inside the archive; empty means the archive root.
    #[serde(default)]
    pub home: String,
    /// SPDX id of the runtime; recorded in the marker for the about page.
    #[serde(default)]
    pub license: Option<String>,
    /// Where the build came from (source tarball, CI job, …).
    #[serde(default)]
    pub source: Option<String>,
}

impl AndroidPackIndex {
    /// Parses an index document.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Parse`] for malformed JSON and
    /// [`ErrorKind::Unsupported`] for an unknown schema.
    pub fn parse(bytes: &[u8]) -> Result<Self> {
        let index: Self = serde_json::from_slice(bytes).map_err(|error| {
            Error::with_detail(
                ErrorKind::Parse,
                "error.java.android_index_parse",
                error.to_string(),
            )
        })?;
        if index.schema != ANDROID_PACK_INDEX_SCHEMA {
            return Err(Error::with_detail(
                ErrorKind::Unsupported,
                "error.java.android_index_schema",
                format!(
                    "index schema {}, expected {ANDROID_PACK_INDEX_SCHEMA}",
                    index.schema
                ),
            ));
        }
        Ok(index)
    }

    /// Packs that can run on `arch`, newest major first.
    #[must_use]
    pub fn for_arch(&self, arch: JavaArch) -> Vec<&AndroidPack> {
        let mut packs: Vec<&AndroidPack> =
            self.packs.iter().filter(|pack| pack.arch == arch).collect();
        packs.sort_by_key(|pack| std::cmp::Reverse(pack.major));
        packs
    }

    /// Selects the pack for `major` on `arch`.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::NotFound`] when the index has no such build.
    pub fn select(&self, arch: JavaArch, major: u32) -> Result<&AndroidPack> {
        self.packs
            .iter()
            .find(|pack| pack.arch == arch && pack.major == major)
            .ok_or_else(|| {
                Error::with_detail(
                    ErrorKind::NotFound,
                    "error.java.android_pack_missing",
                    format!("Java {major} for {arch}"),
                )
            })
    }
}

/// Completion marker of an installed pack.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AndroidPackMarker {
    pub schema_version: u32,
    pub id: String,
    pub major: u32,
    pub arch: JavaArch,
    pub version: String,
    /// Empty for a runtime bundled in the APK (no download URL).
    #[serde(default)]
    pub url: String,
    /// Empty for a runtime bundled in the APK; only index installs pin one.
    #[serde(default)]
    pub sha256: String,
    /// Relative runtime home; empty means the runtime directory itself.
    #[serde(default)]
    pub home: String,
    pub installed_at_ms: u64,
    #[serde(default)]
    pub size_bytes: u64,
    #[serde(default)]
    pub license: Option<String>,
    #[serde(default)]
    pub source: Option<String>,
}

impl AndroidPackMarker {
    /// Reads the marker of `id`, returning `None` for an incomplete or
    /// unreadable directory.
    #[must_use]
    pub fn load(root: &Path, id: &str) -> Option<Self> {
        let bytes = fs::read(root.join("runtimes").join(id).join(ANDROID_PACK_MARKER)).ok()?;
        let marker: Self = serde_json::from_slice(&bytes).ok()?;
        (marker.schema_version == ANDROID_PACK_MARKER_SCHEMA
            && marker.id == id
            && safe_relative(&marker.home))
        .then_some(marker)
    }

    /// Directory containing the runtime (`release`, `lib/`).
    #[must_use]
    pub fn home_dir(&self, root: &Path) -> PathBuf {
        let directory = root.join("runtimes").join(&self.id);
        if self.home.trim().is_empty() {
            directory
        } else {
            directory.join(self.home.trim())
        }
    }
}

/// Installs and removes Android runtime packs under `<root>/runtimes`.
pub struct AndroidPackManager {
    root: PathBuf,
    downloader: Arc<Downloader>,
    table: MirrorTable,
    source: DownloadSource,
    region: Region,
}

impl AndroidPackManager {
    #[must_use]
    pub fn new(
        root: impl Into<PathBuf>,
        downloader: Arc<Downloader>,
        table: MirrorTable,
        source: DownloadSource,
        region: Region,
    ) -> Self {
        Self {
            root: root.into(),
            downloader,
            table,
            source,
            region,
        }
    }

    /// Every complete pack, newest Java first.
    #[must_use]
    pub fn installed(&self) -> Vec<AndroidPackMarker> {
        let directory = self.root.join("runtimes");
        let Ok(entries) = fs::read_dir(directory) else {
            return Vec::new();
        };
        let mut markers: Vec<AndroidPackMarker> = entries
            .flatten()
            .filter(|entry| entry.file_type().is_ok_and(|kind| kind.is_dir()))
            .filter_map(|entry| {
                AndroidPackMarker::load(&self.root, &entry.file_name().to_string_lossy())
            })
            .collect();
        markers.sort_by(|left, right| {
            right
                .major
                .cmp(&left.major)
                .then_with(|| left.id.cmp(&right.id))
        });
        markers
    }

    /// Fetches and parses the index at `url`.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::InvalidInput`] for an empty URL and network/parse
    /// errors otherwise.
    pub async fn index(&self, url: &str) -> Result<AndroidPackIndex> {
        let url = url.trim();
        if url.is_empty() {
            return Err(Error::new(
                ErrorKind::InvalidInput,
                "error.java.android_index_unset",
            ));
        }
        let cache_key = format!(
            "android-runtime-index-{}",
            hex_prefix(Sha256::digest(url.as_bytes()).as_slice(), 16)
        );
        let urls = self.table.candidates(url, self.source, self.region);
        let fetched = self.downloader.fetch_bytes(urls, &cache_key).await?;
        AndroidPackIndex::parse(&fetched.bytes)
    }

    /// Downloads, verifies and installs `pack`.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::InvalidInput`] for an unsafe id or a malformed
    /// SHA-256, and network/I/O/parse errors from the download and extraction.
    pub async fn install(
        &self,
        pack: &AndroidPack,
        cx: &fg_task::TaskCx,
    ) -> Result<AndroidPackMarker> {
        validate_pack(pack)?;
        if let Some(marker) = self.installed_marker(pack) {
            return Ok(marker);
        }
        cx.check()?;
        let archive = self.download_archive(pack, cx).await?;
        self.install_from_archive(pack, &archive)
    }

    /// Downloads and installs `pack` without a task graph.
    ///
    /// The launch planner uses this for an on-demand runtime: preparation is
    /// already a blocking step there and no [`fg_task::TaskCx`] exists. The
    /// archive and content-addressed cache are shared with the task-driven
    /// installer, so a later manual install reuses the same download.
    ///
    /// # Errors
    ///
    /// Same as [`AndroidPackManager::install`]: an invalid pack, network
    /// failures, a corrupt archive or an ABI mismatch.
    pub async fn ensure_installed(&self, pack: &AndroidPack) -> Result<AndroidPackMarker> {
        validate_pack(pack)?;
        if let Some(marker) = self.installed_marker(pack) {
            return Ok(marker);
        }
        let archive = self.download_archive_default(pack).await?;
        self.install_from_archive(pack, &archive)
    }

    /// A marker that already describes exactly this pack build.
    fn installed_marker(&self, pack: &AndroidPack) -> Option<AndroidPackMarker> {
        AndroidPackMarker::load(&self.root, &pack.id).filter(|marker| {
            marker.version == pack.version && marker.sha256.eq_ignore_ascii_case(&pack.sha256)
        })
    }

    /// Installs a pack from an already downloaded archive.
    ///
    /// Used by [`AndroidPackManager::install`] and by the offline-pack import
    /// path; the archive is validated with the same marker and layout checks.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Parse`] for an unsafe or incomplete archive and
    /// I/O errors while replacing the runtime directory.
    pub fn install_from_archive(
        &self,
        pack: &AndroidPack,
        archive: &Path,
    ) -> Result<AndroidPackMarker> {
        validate_pack(pack)?;
        let runtimes = self.root.join("runtimes");
        fs::create_dir_all(&runtimes)?;
        let staging = runtimes.join(format!(".{}.tmp", pack.id));
        if staging.exists() {
            fs::remove_dir_all(&staging)?;
        }
        fs::create_dir_all(&staging)?;
        let result = (|| -> Result<AndroidPackMarker> {
            extract_zip(archive, &staging)?;
            let home = if pack.home.trim().is_empty() {
                staging.clone()
            } else {
                staging.join(pack.home.trim())
            };
            let arch = validate_home(&home, pack.arch)?;
            let marker = AndroidPackMarker {
                schema_version: ANDROID_PACK_MARKER_SCHEMA,
                id: pack.id.clone(),
                major: pack.major,
                arch,
                version: pack.version.clone(),
                url: pack.url.clone(),
                sha256: pack.sha256.to_ascii_lowercase(),
                home: pack.home.trim().to_string(),
                installed_at_ms: now_ms(),
                size_bytes: fs::metadata(archive)
                    .map(|metadata| metadata.len())
                    .unwrap_or(0),
                license: pack.license.clone(),
                source: pack.source.clone(),
            };
            let bytes = serde_json::to_vec_pretty(&marker).map_err(|error| {
                Error::with_detail(
                    ErrorKind::Internal,
                    "error.java.android_pack_marker",
                    error.to_string(),
                )
            })?;
            write_atomic(&staging.join(ANDROID_PACK_MARKER), &bytes)?;
            Ok(marker)
        })();

        match result {
            Ok(marker) => {
                let target = runtimes.join(&pack.id);
                if target.exists() {
                    fs::remove_dir_all(&target)?;
                }
                fs::rename(&staging, &target)?;
                Ok(marker)
            }
            Err(error) => {
                let _ = fs::remove_dir_all(&staging);
                Err(error)
            }
        }
    }

    /// Deletes an installed pack and its cached archive.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::NotFound`] when the pack is not installed.
    pub fn remove(&self, id: &str) -> Result<AndroidPackMarker> {
        let marker = AndroidPackMarker::load(&self.root, id).ok_or_else(|| {
            Error::with_detail(
                ErrorKind::NotFound,
                "error.java.android_pack_not_installed",
                id.to_string(),
            )
        })?;
        fs::remove_dir_all(self.root.join("runtimes").join(&marker.id))?;
        let _ = fs::remove_file(
            self.root
                .join("cache")
                .join("android-packs")
                .join(format!("{}.zip", marker.id)),
        );
        Ok(marker)
    }

    async fn download_archive(&self, pack: &AndroidPack, cx: &fg_task::TaskCx) -> Result<PathBuf> {
        let ctx = DownloadCtx {
            cancel: cx.cancel_handle(),
            progress: Arc::new(PackSink { cx: cx.clone() }),
        };
        self.download_archive_with(pack, ctx).await
    }

    async fn download_archive_default(&self, pack: &AndroidPack) -> Result<PathBuf> {
        self.download_archive_with(pack, DownloadCtx::default())
            .await
    }

    async fn download_archive_with(&self, pack: &AndroidPack, ctx: DownloadCtx) -> Result<PathBuf> {
        let directory = self.root.join("cache").join("android-packs");
        fs::create_dir_all(&directory)?;
        let archive = directory.join(format!("{}.zip", pack.id));
        if archive.is_file() && sha256_file(&archive)? == pack.sha256.to_ascii_lowercase() {
            return Ok(archive);
        }
        let urls = self.table.candidates(&pack.url, self.source, self.region);
        let candidates = urls
            .into_iter()
            .map(|url| Candidate::parse(&url))
            .collect::<Result<Vec<_>>>()?;
        let mut request =
            DownloadRequest::new(&archive, candidates).with_priority(Priority::Library);
        if pack.size > 0 {
            request = request.with_size_hint(pack.size);
        }
        request = request.with_sha256(pack.sha256.to_ascii_lowercase());
        self.downloader.download_with(request, ctx).await?;
        Ok(archive)
    }
}

struct PackSink {
    cx: fg_task::TaskCx,
}

impl fg_net::ProgressSink for PackSink {
    fn on_bytes(&self, bytes: u64) {
        self.cx.advance(bytes);
    }
}

/// Rejects unsafe ids and hashes before touching the filesystem or network.
fn validate_pack(pack: &AndroidPack) -> Result<()> {
    validate_runtime_id(&pack.id)?;
    if pack.sha256.len() != 64 || !pack.sha256.bytes().all(|byte| byte.is_ascii_hexdigit()) {
        return Err(Error::with_detail(
            ErrorKind::InvalidInput,
            "error.java.android_pack_sha256",
            format!("{}: {:?}", pack.id, pack.sha256),
        ));
    }
    if pack.url.trim().is_empty() {
        return Err(Error::with_detail(
            ErrorKind::InvalidInput,
            "error.java.android_pack_url",
            pack.id.clone(),
        ));
    }
    if !safe_relative(pack.home.trim()) {
        return Err(Error::with_detail(
            ErrorKind::InvalidInput,
            "error.java.android_pack_home",
            format!("{}: {:?}", pack.id, pack.home),
        ));
    }
    Ok(())
}

/// Whether `home` is empty or a relative path that cannot leave the runtime.
fn safe_relative(home: &str) -> bool {
    let path = Path::new(home);
    !path.is_absolute()
        && !path
            .components()
            .any(|component| matches!(component, Component::ParentDir | Component::Prefix(_)))
}

/// Checks that `home` is a complete runtime and that its ABI matches `expected`.
fn validate_home(home: &Path, expected: JavaArch) -> Result<JavaArch> {
    if !home.join("release").is_file() {
        return Err(Error::with_detail(
            ErrorKind::Parse,
            "error.java.android_pack_release",
            home.display().to_string(),
        ));
    }
    let jvm = android_jvm_library(home).ok_or_else(|| {
        Error::with_detail(
            ErrorKind::Parse,
            "error.java.android_pack_jvm",
            home.display().to_string(),
        )
    })?;
    // `libjli.so` is optional: the native launcher falls back to
    // `JNI_CreateJavaVM`.
    let arch = Release::read(home)
        .and_then(|release| release.os_arch)
        .map(|arch| JavaArch::parse(&arch))
        .filter(|arch| *arch != JavaArch::Unknown)
        .or_else(|| detect_binary_arch(&jvm))
        .unwrap_or(JavaArch::Unknown);
    if arch != expected && arch != JavaArch::Unknown {
        return Err(Error::with_detail(
            ErrorKind::Unsupported,
            "error.java.android_pack_arch",
            format!("pack is {arch}, device is {expected}"),
        ));
    }
    let _ = android_jli_library(home);
    Ok(arch)
}

fn extract_zip(archive: &Path, destination: &Path) -> Result<()> {
    let file = fs::File::open(archive)?;
    let mut zip = ZipArchive::new(file).map_err(|error| {
        Error::with_detail(
            ErrorKind::Parse,
            "error.java.android_pack_zip",
            format!("{}: {error}", archive.display()),
        )
    })?;
    for index in 0..zip.len() {
        let mut entry = zip.by_index(index).map_err(|error| {
            Error::with_detail(
                ErrorKind::Parse,
                "error.java.android_pack_zip",
                format!("{}: {error}", archive.display()),
            )
        })?;
        if entry.is_dir() {
            continue;
        }
        // `enclosed_name` rejects absolute paths and `..`; an archive without
        // a safe name is skipped rather than written outside the runtime.
        let Some(name) = entry.enclosed_name() else {
            continue;
        };
        let target = destination.join(&name);
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        let mut output = fs::File::create(&target)?;
        std::io::copy(&mut entry, &mut output)?;
        output.flush()?;
        drop(output);
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let name = name.to_string_lossy();
            let mode = if name.ends_with(".so") || name.starts_with("bin/") {
                0o755
            } else {
                0o644
            };
            fs::set_permissions(&target, fs::Permissions::from_mode(mode))?;
        }
    }
    Ok(())
}

fn sha256_file(path: &Path) -> Result<String> {
    let mut hasher = Sha256::new();
    let mut file = fs::File::open(path)?;
    std::io::copy(&mut file, &mut hasher)?;
    Ok(hex_prefix(hasher.finalize().as_slice(), 32))
}

fn hex_prefix(bytes: &[u8], length: usize) -> String {
    bytes
        .iter()
        .take(length)
        .map(|byte| format!("{byte:02x}"))
        .collect()
}

#[cfg(test)]
mod tests {
    use zip::{ZipWriter, write::SimpleFileOptions};

    use super::*;

    fn release(arch: &str) -> String {
        format!("IMPLEMENTOR=\"Fograin\"\nJAVA_VERSION=\"17.0.12\"\nOS_ARCH=\"{arch}\"\n")
    }

    fn pack(index: &mut u32, arch: JavaArch) -> AndroidPack {
        *index += 1;
        AndroidPack {
            id: format!("android-jre17-{}", arch.as_rule_str()),
            major: 17,
            arch,
            version: "17.0.12".to_string(),
            url: format!("https://example.invalid/pack-{}.zip", arch.as_rule_str()),
            sha256: "a".repeat(64),
            size: 0,
            home: String::new(),
            license: Some("GPL-2.0-with-classpath-exception".to_string()),
            source: None,
        }
    }

    fn runtime_zip(path: &Path, arch: &str) {
        let file = fs::File::create(path).expect("zip");
        let mut zip = ZipWriter::new(file);
        let options = SimpleFileOptions::default();
        for (name, contents) in [
            ("release", release(arch)),
            ("lib/server/libjvm.so", "jvm".to_string()),
            ("lib/libjli.so", "jli".to_string()),
        ] {
            zip.start_file(name, options).expect("entry");
            zip.write_all(contents.as_bytes()).expect("write");
        }
        zip.finish().expect("finish");
    }

    fn manager(root: &Path) -> AndroidPackManager {
        AndroidPackManager::new(
            root,
            Arc::new(Downloader::new(root).expect("downloader")),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
    }

    #[test]
    fn parses_and_selects_packs() {
        let index = AndroidPackIndex::parse(
            br#"{
                "schema": 1,
                "packs": [
                    {"id":"jre17-arm64","major":17,"arch":"arm64","version":"17.0.12",
                     "url":"https://example.invalid/a.zip","sha256":"aabb"},
                    {"id":"jre21-arm64","major":21,"arch":"arm64","version":"21.0.9",
                     "url":"https://example.invalid/b.zip","sha256":"ccdd"}
                ]
            }"#,
        )
        .expect("parse");
        assert_eq!(index.for_arch(JavaArch::Arm64).len(), 2);
        assert_eq!(index.for_arch(JavaArch::Arm64)[0].major, 21);
        assert_eq!(
            index.select(JavaArch::Arm64, 17).expect("17").id,
            "jre17-arm64"
        );
        assert_eq!(
            index
                .select(JavaArch::Arm64, 8)
                .expect_err("missing")
                .message_key,
            "error.java.android_pack_missing"
        );
        assert!(
            index
                .select(JavaArch::X86_64, 17)
                .expect_err("wrong arch")
                .message_key
                == "error.java.android_pack_missing"
        );
    }

    #[test]
    fn rejects_an_unknown_schema() {
        let error = AndroidPackIndex::parse(br#"{"schema": 99, "packs": []}"#).expect_err("schema");
        assert_eq!(error.message_key, "error.java.android_index_schema");
    }

    #[test]
    fn installs_a_pack_atomically_and_writes_a_marker() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        let mut pack = pack(&mut 0, JavaArch::Arm64);
        pack.sha256 = sha256_file(&archive).expect("hash");

        let manager = manager(directory.path());
        let marker = manager
            .install_from_archive(&pack, &archive)
            .expect("install");
        assert_eq!(marker.id, pack.id);
        assert_eq!(marker.arch, JavaArch::Arm64);
        assert!(marker.home_dir(directory.path()).join("release").is_file());
        assert!(android_jvm_library(&marker.home_dir(directory.path())).is_some());

        let installed = manager.installed();
        assert_eq!(installed.len(), 1);
        assert_eq!(installed[0].id, pack.id);

        // Staging directories never survive a successful install.
        let leftover: Vec<_> = fs::read_dir(directory.path().join("runtimes"))
            .expect("runtimes")
            .flatten()
            .filter(|entry| entry.file_name().to_string_lossy().starts_with('.'))
            .collect();
        assert!(leftover.is_empty(), "{leftover:?}");
    }

    #[tokio::test]
    async fn ensure_installed_reuses_a_complete_pack_without_network() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        let mut pack = pack(&mut 0, JavaArch::Arm64);
        pack.sha256 = sha256_file(&archive).expect("hash");
        // Keep an unreachable URL: reaching the network here would fail or hang.
        pack.url = "https://example.invalid/never.zip".to_string();

        let manager = manager(directory.path());
        let installed = manager
            .install_from_archive(&pack, &archive)
            .expect("install");
        let reused = manager.ensure_installed(&pack).await.expect("reuse");
        assert_eq!(reused.id, installed.id);
        assert_eq!(reused.sha256, installed.sha256);
    }

    #[test]
    fn rejects_a_pack_for_another_abi() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        let mut pack = pack(&mut 0, JavaArch::X86_64);
        pack.sha256 = sha256_file(&archive).expect("hash");
        let error = manager(directory.path())
            .install_from_archive(&pack, &archive)
            .expect_err("arch mismatch");
        assert_eq!(error.message_key, "error.java.android_pack_arch");
        // A failed install must not leave a directory the scanner accepts.
        assert!(!directory.path().join("runtimes").join(&pack.id).exists());
    }

    #[test]
    fn rejects_an_incomplete_archive() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        let file = fs::File::create(&archive).expect("zip");
        let mut zip = ZipWriter::new(file);
        zip.start_file("release", SimpleFileOptions::default())
            .expect("entry");
        zip.write_all(b"JAVA_VERSION=\"17.0.12\"\nOS_ARCH=\"aarch64\"\n")
            .expect("write");
        zip.finish().expect("finish");
        let mut pack = pack(&mut 0, JavaArch::Arm64);
        pack.sha256 = sha256_file(&archive).expect("hash");
        let error = manager(directory.path())
            .install_from_archive(&pack, &archive)
            .expect_err("missing jvm");
        assert_eq!(error.message_key, "error.java.android_pack_jvm");
    }

    #[test]
    fn rejects_unsafe_ids_and_hashes() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        for id in ["", ".", "..", "../escape", "a/b"] {
            let mut pack = pack(&mut 0, JavaArch::Arm64);
            pack.id = id.to_string();
            let error = manager(directory.path())
                .install_from_archive(&pack, &archive)
                .expect_err("unsafe id");
            assert_eq!(error.message_key, "error.java.runtime_id");
        }
        let mut pack = pack(&mut 0, JavaArch::Arm64);
        pack.sha256 = "not-a-hash".to_string();
        let error = manager(directory.path())
            .install_from_archive(&pack, &archive)
            .expect_err("bad hash");
        assert_eq!(error.message_key, "error.java.android_pack_sha256");
    }

    #[test]
    fn rejects_a_home_that_escapes_the_runtime() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        for home in ["..", "../escape", "/absolute"] {
            let mut pack = pack(&mut 0, JavaArch::Arm64);
            pack.home = home.to_string();
            pack.sha256 = sha256_file(&archive).expect("hash");
            let error = manager(directory.path())
                .install_from_archive(&pack, &archive)
                .expect_err("unsafe home");
            assert_eq!(error.message_key, "error.java.android_pack_home");
        }
    }

    #[test]
    fn removes_an_installed_pack() {
        let directory = tempfile::tempdir().expect("tempdir");
        let archive = directory.path().join("pack.zip");
        runtime_zip(&archive, "aarch64");
        let mut pack = pack(&mut 0, JavaArch::Arm64);
        pack.sha256 = sha256_file(&archive).expect("hash");
        let manager = manager(directory.path());
        manager
            .install_from_archive(&pack, &archive)
            .expect("install");
        let marker = manager.remove(&pack.id).expect("remove");
        assert_eq!(marker.id, pack.id);
        assert!(manager.installed().is_empty());
        assert_eq!(
            manager
                .remove(&pack.id)
                .expect_err("already removed")
                .message_key,
            "error.java.android_pack_not_installed"
        );
    }

    #[tokio::test]
    async fn empty_index_url_is_rejected_before_network() {
        let directory = tempfile::tempdir().expect("tempdir");
        let error = manager(directory.path())
            .index("   ")
            .await
            .expect_err("empty url");
        assert_eq!(error.message_key, "error.java.android_index_unset");
    }
}
