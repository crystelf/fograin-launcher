use std::{
    fs,
    path::{Path, PathBuf},
};

use serde::{Deserialize, Serialize};

use crate::error::{Error, ErrorKind, Result};

/// Current `launcher.toml` schema version. Bump it when the layout changes.
pub const SCHEMA_VERSION: u32 = 1;

/// How the launcher should choose its color theme (§4.1.1).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ThemePreference {
    #[default]
    System,
    Light,
    Dark,
}

impl ThemePreference {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::System => "system",
            Self::Light => "light",
            Self::Dark => "dark",
        }
    }
}

/// UI language (`[appearance] language`).
///
/// `System` follows the host locale. The four explicit values match the
/// `values-*` folders the Compose resources module ships.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum LanguagePreference {
    #[default]
    #[serde(rename = "system")]
    System,
    #[serde(rename = "zh-Hans")]
    SimplifiedChinese,
    #[serde(rename = "zh-Hant")]
    TraditionalChinese,
    #[serde(rename = "en")]
    English,
    #[serde(rename = "ja")]
    Japanese,
}

impl LanguagePreference {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::System => "system",
            Self::SimplifiedChinese => "zh-Hans",
            Self::TraditionalChinese => "zh-Hant",
            Self::English => "en",
            Self::Japanese => "ja",
        }
    }

    /// Parses a `launcher.toml` / RPC value. Unknown values fall back to the
    /// system language instead of rejecting the whole config.
    #[must_use]
    pub const fn from_value(value: &str) -> Self {
        match value.as_bytes() {
            b"zh-Hans" | b"zh-CN" | b"zh_cn" => Self::SimplifiedChinese,
            b"zh-Hant" | b"zh-TW" | b"zh-HK" => Self::TraditionalChinese,
            b"en" | b"en-US" | b"en-GB" => Self::English,
            b"ja" | b"ja-JP" => Self::Japanese,
            _ => Self::System,
        }
    }
}

/// Which destination opens after a cold start (`[general] initial_page`).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum InitialPage {
    #[default]
    Home,
    Library,
    Downloads,
}

impl InitialPage {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Home => "home",
            Self::Library => "library",
            Self::Downloads => "downloads",
        }
    }
}

/// The concrete theme after resolving [`ThemePreference::System`].
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum ResolvedTheme {
    Light,
    Dark,
}

impl ResolvedTheme {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Light => "light",
            Self::Dark => "dark",
        }
    }

    #[must_use]
    pub const fn is_dark(self) -> bool {
        matches!(self, Self::Dark)
    }
}

/// Global launcher settings (`launcher.toml`).
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct LauncherConfig {
    pub schema_version: u32,
    pub appearance: AppearanceConfig,
    pub general: GeneralConfig,
    pub game: GameConfig,
    pub java: JavaConfig,
    pub download: DownloadConfig,
    pub network: NetworkConfig,
    /// Android-only launch options. Desktop builds ignore the section, which
    /// keeps one config file portable between hosts.
    pub android: AndroidConfig,
}

impl Default for LauncherConfig {
    fn default() -> Self {
        Self::new()
    }
}

impl LauncherConfig {
    #[must_use]
    pub fn new() -> Self {
        Self {
            schema_version: SCHEMA_VERSION,
            appearance: AppearanceConfig::default(),
            general: GeneralConfig::default(),
            game: GameConfig::default(),
            java: JavaConfig::default(),
            download: DownloadConfig::default(),
            network: NetworkConfig::default(),
            android: AndroidConfig::default(),
        }
    }

    fn normalize(mut self) -> Self {
        // Schema v1 is current. Unknown future versions are left untouched for
        // the migration chain in §5.2, but missing/old versions are upgraded.
        if self.schema_version == 0 {
            self.schema_version = SCHEMA_VERSION;
        }
        self.download = self.download.clamped();
        self.appearance.accent = normalize_accent(&self.appearance.accent);
        self.game.normalize();
        self.android.normalize();
        self
    }
}

/// Renderer exposed by the 0.2.0 build.
///
/// Krypton (NG-GL4ES) and Zink stay implemented, packaged and listed in
/// [`AndroidConfig::RENDERERS`], but 0.2.0 only signs off on GL4ES. Keeping the
/// id here lets the config and the launch planner agree on the pinned backend.
pub const DEFAULT_ANDROID_RENDERER: &str = "gl4es";

/// `[android]` — options that only affect the embedded Android runtime.
///
/// Renderers are ids, not library names: the mapping to `libng_gl4es.so` /
/// `libgl4es.so` / `libEGL_mesa.so` lives in `fg-game::launch` so a config file
/// cannot inject an arbitrary `dlopen` path.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct AndroidConfig {
    /// `gl4es`; the other ids are normalized to it until they are re-exposed.
    pub renderer: String,
    /// Pinned runtime pack id; empty selects the pack matching the version.
    pub runtime_id: String,
    /// Render scale, `0.5..=1.0`.
    pub resolution_scale: f32,
    /// Ask the display for its maximum refresh rate.
    pub max_refresh_rate: bool,
    /// Keep the screen on while a game session runs.
    pub keep_screen_on: bool,
    pub show_fps: bool,
    pub show_memory: bool,
    /// `build` (place/break) or `fight` (attack) touch gestures.
    pub gesture_mode: String,
    /// Long-press action in `fight` mode: `attack`, `use` or `none`.
    pub long_press_action: String,
    /// Mouse sensitivity multiplier, `0.2..=3.0`.
    pub mouse_speed: f32,
    /// Virtual-cursor sensitivity multiplier, `0.2..=3.0`.
    pub cursor_speed: f32,
    /// Runtime pack index URL; empty disables pack installation so a build
    /// without a published index still starts and reports a clear error.
    pub pack_index_url: String,
}

impl Default for AndroidConfig {
    fn default() -> Self {
        Self {
            renderer: DEFAULT_ANDROID_RENDERER.to_string(),
            runtime_id: String::new(),
            resolution_scale: 1.0,
            max_refresh_rate: true,
            keep_screen_on: true,
            show_fps: false,
            show_memory: false,
            gesture_mode: "build".to_string(),
            long_press_action: "attack".to_string(),
            mouse_speed: 1.0,
            cursor_speed: 1.0,
            pack_index_url: String::new(),
        }
    }
}

/// Index the release workflow publishes next to the APK. Keeping the default
/// here means a fresh install can download a fallback runtime without the user
/// editing `launcher.toml` first. Use the latest stable release rather than the
/// optional `runtime-packs` tag: the dedicated release is not required for a
/// normal release, and a missing tag made every fresh install report a network
/// failure on the Java runtime page.
pub const DEFAULT_ANDROID_PACK_INDEX: &str = "https://github.com/crystelf/fograin-launcher/releases/latest/download/android-runtime-index.json";

impl AndroidConfig {
    /// Renderer ids the runtime understands.
    pub const RENDERERS: &'static [&'static str] = &["krypton", "gl4es", "zink"];
    /// Gesture modes understood by the touch layer.
    pub const GESTURE_MODES: &'static [&'static str] = &["build", "fight"];
    /// Long-press actions understood by the touch layer.
    pub const LONG_PRESS_ACTIONS: &'static [&'static str] = &["attack", "use", "none"];

    /// Clamps numeric fields and normalizes enum-like strings.
    pub fn normalize(&mut self) {
        // 0.2.0 exposes GL4ES only. Accept the other ids in the file but never
        // launch them: a config written before the pin must not select a
        // backend this build does not validate on shipping devices.
        self.renderer = DEFAULT_ANDROID_RENDERER.to_string();
        self.gesture_mode = normalize_choice(&self.gesture_mode, Self::GESTURE_MODES, "build");
        self.long_press_action =
            normalize_choice(&self.long_press_action, Self::LONG_PRESS_ACTIONS, "attack");
        self.resolution_scale = clamp_finite(self.resolution_scale, 0.5, 1.0, 1.0);
        self.mouse_speed = clamp_finite(self.mouse_speed, 0.2, 3.0, 1.0);
        self.cursor_speed = clamp_finite(self.cursor_speed, 0.2, 3.0, 1.0);
        self.runtime_id = self.runtime_id.trim().to_string();
        self.pack_index_url = self.pack_index_url.trim().to_string();
    }
}

/// Returns the matching choice or `fallback` for empty/unknown values.
fn normalize_choice(value: &str, choices: &[&str], fallback: &str) -> String {
    let value = value.trim().to_ascii_lowercase();
    choices
        .iter()
        .find(|choice| **choice == value)
        .map_or_else(|| fallback.to_string(), |choice| (*choice).to_string())
}

/// Clamps a float, replacing NaN and infinities with `fallback`.
fn clamp_finite(value: f32, min: f32, max: f32, fallback: f32) -> f32 {
    if value.is_finite() {
        value.clamp(min, max)
    } else {
        fallback
    }
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct AppearanceConfig {
    pub theme: ThemePreference,
    /// UI language; [`LanguagePreference::System`] follows the host locale.
    #[serde(deserialize_with = "deserialize_language")]
    pub language: LanguagePreference,
    /// Accent choice: `auto` follows the system accent (Material You on
    /// Android), any `#RRGGBB` value pins a custom seed colour.
    pub accent: String,
}

impl Default for AppearanceConfig {
    fn default() -> Self {
        Self {
            theme: ThemePreference::System,
            language: LanguagePreference::System,
            accent: "auto".to_string(),
        }
    }
}

/// Which identity the home header prefers (`[general] default_display_account`).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum DisplayAccount {
    /// Prefer the Crystelf Lab identity once signed in.
    #[default]
    Community,
    /// Always show the launcher's Minecraft account.
    Launcher,
}

impl DisplayAccount {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Community => "community",
            Self::Launcher => "launcher",
        }
    }
}

/// `[general]` — shell behaviour shared by every platform.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct GeneralConfig {
    /// Destination shown after a cold start.
    pub initial_page: InitialPage,
    /// Identity preference for the home header.
    pub default_display_account: DisplayAccount,
}

/// `[game]` — defaults inherited by every instance (§5.2, §8.3).
///
/// An instance only stores fields that differ from these values; the UI shows
/// "inherit" for the rest. `memory_mb = 0` means "automatic" and is resolved
/// from physical memory and the instance's mod count.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct GameConfig {
    /// Offline player name used before an account is selected.
    pub username: String,
    /// Default heap in MiB; `0` selects the automatic policy.
    pub memory_mb: u32,
    /// Preferred Java home; empty means automatic discovery and matching.
    pub java: Option<PathBuf>,
    /// Extra JVM arguments appended to every instance that does not override
    /// them.
    pub jvm_args: String,
    /// Default window size; `None` lets the game choose.
    pub resolution: Option<[u32; 2]>,
    pub fullscreen: bool,
    /// Show the game log window when a session starts.
    pub show_log: bool,
    /// Complete missing game files before launching.
    pub auto_complete_resources: bool,
}

impl Default for GameConfig {
    fn default() -> Self {
        Self {
            username: "Steve".to_string(),
            memory_mb: 0,
            java: None,
            jvm_args: String::new(),
            resolution: None,
            fullscreen: false,
            show_log: false,
            auto_complete_resources: true,
        }
    }
}

/// `[java]` — managed runtime policy.
///
/// A missing exact major is repaired by downloading the vendor runtime that
/// matches the version's `javaVersion` when [`JavaConfig::auto_download`] is
/// on. The download is a normal task graph, so the UI can show progress and
/// the user can cancel it.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct JavaConfig {
    /// Download the required runtime automatically during install and launch.
    pub auto_download: bool,
}

impl Default for JavaConfig {
    fn default() -> Self {
        Self {
            auto_download: true,
        }
    }
}

impl GameConfig {
    /// Clamps user input to values the launch path can honour.
    pub fn normalize(&mut self) {
        self.username = self.username.trim().to_string();
        if self.username.is_empty() {
            self.username = "Steve".to_string();
        }
        if self.memory_mb != 0 {
            self.memory_mb = self.memory_mb.clamp(512, 65_536);
        }
        if let Some([width, height]) = self.resolution {
            self.resolution = if width == 0 || height == 0 {
                None
            } else {
                Some([width.max(320), height.max(240)])
            };
        }
    }
}

/// Preferred source ordering for downloads (§6.1).
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum DownloadSource {
    /// Region-aware: mirrors first in mainland China, official first elsewhere.
    #[default]
    Auto,
    /// Official sources first, mirrors as the fallback.
    Official,
    /// Mirrors first, official as the fallback.
    Mirror,
}

impl DownloadSource {
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Official => "official",
            Self::Mirror => "mirror",
        }
    }
}

/// `[download]` — engine limits and source preferences (§6.2).
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct DownloadConfig {
    /// Source preference for file downloads.
    pub source: DownloadSource,
    /// Source preference for version lists and other metadata.
    pub version_source: DownloadSource,
    /// Global concurrent connection cap. `0` derives `min(cpu * 4, 64)`.
    pub concurrency: u32,
    /// Per-host concurrent request cap.
    pub per_host: u32,
    /// Global bandwidth cap in KiB/s. `0` means unlimited.
    pub rate_limit_kib: u32,
    /// Parallel segments for large files. `1` disables segmented downloads.
    pub segments: u32,
    /// Files at least this large are split into segments. `0` disables splitting.
    pub segment_threshold_mb: u32,
    /// Attempts per candidate URL before moving to the next one.
    pub retries: u32,
}

impl Default for DownloadConfig {
    fn default() -> Self {
        Self {
            source: DownloadSource::Auto,
            version_source: DownloadSource::Auto,
            concurrency: 0,
            per_host: 32,
            rate_limit_kib: 0,
            segments: 4,
            segment_threshold_mb: 16,
            retries: 5,
        }
    }
}

impl DownloadConfig {
    /// Global concurrency limit, resolving the `0` (automatic) sentinel.
    #[must_use]
    pub fn effective_concurrency(&self) -> usize {
        if self.concurrency == 0 {
            let cpus = std::thread::available_parallelism().map_or(4, |value| value.get());
            (cpus * 4).clamp(4, 64)
        } else {
            self.concurrency.clamp(1, 128) as usize
        }
    }

    /// Bandwidth limit in bytes per second; `0` means unlimited.
    #[must_use]
    pub fn rate_limit_bytes(&self) -> u64 {
        u64::from(self.rate_limit_kib) * 1024
    }

    /// Segment count, clamped to the supported range.
    #[must_use]
    pub fn effective_segments(&self) -> usize {
        self.segments.clamp(1, 16) as usize
    }

    /// Byte threshold above which a file is fetched in segments.
    #[must_use]
    pub fn segment_threshold(&self) -> u64 {
        u64::from(self.segment_threshold_mb) * 1024 * 1024
    }

    fn clamped(mut self) -> Self {
        self.concurrency = self.concurrency.min(128);
        self.per_host = self.per_host.clamp(1, 128);
        self.retries = self.retries.clamp(1, 20);
        self.segments = self.segments.clamp(1, 16);
        self
    }
}

/// `[network]` — proxy and timeout settings.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct NetworkConfig {
    /// `auto` (system/environment), `none`, or a proxy URL such as
    /// `http://127.0.0.1:7890` or `socks5://127.0.0.1:1080`.
    pub proxy: String,
    /// Connect and read timeout in seconds.
    pub timeout_secs: u32,
}

impl Default for NetworkConfig {
    fn default() -> Self {
        Self {
            proxy: "auto".to_string(),
            timeout_secs: 10,
        }
    }
}

impl NetworkConfig {
    /// Timeout as a duration, clamped to a sane range.
    #[must_use]
    pub fn timeout(&self) -> std::time::Duration {
        std::time::Duration::from_secs(u64::from(self.timeout_secs.clamp(1, 300)))
    }
}

/// Tolerant language deserializer: a hand-edited unknown value falls back to
/// the system language instead of rejecting every other setting in the file.
fn deserialize_language<'de, D>(
    deserializer: D,
) -> std::result::Result<LanguagePreference, D::Error>
where
    D: serde::Deserializer<'de>,
{
    let value = String::deserialize(deserializer)?;
    Ok(LanguagePreference::from_value(&value))
}

/// Normalizes an accent value: `auto` or an upper-case `#RRGGBB` seed.
#[must_use]
pub fn normalize_accent(value: &str) -> String {
    let trimmed = value.trim();
    if trimmed.eq_ignore_ascii_case("auto") || trimmed.is_empty() {
        return "auto".to_string();
    }
    let hex = trimmed.strip_prefix('#').unwrap_or(trimmed);
    if hex.len() == 6 && hex.bytes().all(|byte| byte.is_ascii_hexdigit()) {
        format!("#{}", hex.to_ascii_uppercase())
    } else {
        "auto".to_string()
    }
}

/// Path of the global settings file inside the launcher data root.
#[must_use]
pub fn config_path(root: &Path) -> PathBuf {
    root.join("launcher.toml")
}

/// Reads `launcher.toml`; a missing file yields defaults.
pub fn read_config(root: &Path) -> Result<LauncherConfig> {
    let path = config_path(root);

    match fs::read_to_string(&path) {
        Ok(contents) => toml::from_str::<LauncherConfig>(&contents)
            .map(LauncherConfig::normalize)
            .map_err(|error| {
                Error::with_detail(
                    ErrorKind::Parse,
                    "error.config.parse",
                    format!("{}: {error}", path.display()),
                )
            }),
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => Ok(LauncherConfig::new()),
        Err(error) => Err(Error::with_detail(
            ErrorKind::Io,
            "error.config.read",
            format!("{}: {error}", path.display()),
        )),
    }
}

/// Atomically writes `launcher.toml` through a temporary file and rename.
pub fn write_config(root: &Path, config: &LauncherConfig) -> Result<()> {
    fs::create_dir_all(root)?;

    let path = config_path(root);
    let temporary = root.join("launcher.toml.tmp");
    let contents = toml::to_string_pretty(&config.clone().normalize()).map_err(|error| {
        Error::with_detail(
            ErrorKind::Parse,
            "error.config.serialize",
            error.to_string(),
        )
    })?;

    fs::write(&temporary, contents)?;
    fs::rename(&temporary, &path).map_err(|error| {
        Error::with_detail(
            ErrorKind::Io,
            "error.config.write",
            format!("{}: {error}", path.display()),
        )
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn temp_root() -> PathBuf {
        use std::sync::atomic::{AtomicU64, Ordering};

        static NEXT: AtomicU64 = AtomicU64::new(0);
        let unique = NEXT.fetch_add(1, Ordering::Relaxed);
        std::env::temp_dir().join(format!(
            "fograin-config-test-{}-{}-{unique}",
            std::process::id(),
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .expect("clock after epoch")
                .as_nanos()
        ))
    }

    #[test]
    fn missing_file_uses_defaults() {
        let root = temp_root();
        let config = read_config(&root).expect("defaults");
        assert_eq!(config.schema_version, SCHEMA_VERSION);
        assert_eq!(config.appearance.theme, ThemePreference::System);
    }

    #[test]
    fn round_trips_theme_through_toml() {
        let root = temp_root();
        let mut config = LauncherConfig::new();
        config.appearance.theme = ThemePreference::Light;

        write_config(&root, &config).expect("write config");
        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded, config);

        let text = fs::read_to_string(config_path(&root)).expect("read toml");
        assert!(text.contains("theme = \"light\""));

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn resets_a_zero_schema_version() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(
            config_path(&root),
            "schema_version = 0\n[appearance]\ntheme = \"dark\"\n",
        )
        .expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.schema_version, SCHEMA_VERSION);
        assert_eq!(loaded.appearance.theme, ThemePreference::Dark);

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn game_defaults_are_normalised_and_written_back() {
        let root = temp_root();
        let mut config = LauncherConfig::new();

        config.game.username = "  Notch  ".to_string();
        config.game.memory_mb = 999_999;
        config.game.resolution = Some([0, 720]);
        config.game.show_log = true;

        write_config(&root, &config).expect("write config");
        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.game.username, "Notch");
        assert_eq!(loaded.game.memory_mb, 65_536);
        // A zero dimension disables the fixed resolution.
        assert_eq!(loaded.game.resolution, None);
        assert!(loaded.game.show_log);
        assert!(loaded.game.auto_complete_resources);

        let text = fs::read_to_string(config_path(&root)).expect("read toml");
        assert!(text.contains("username = \"Notch\""));
        assert!(text.contains("auto_complete_resources = true"));

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn appearance_language_and_accent_round_trip() {
        let root = temp_root();
        let mut config = LauncherConfig::new();
        config.appearance.language = LanguagePreference::TraditionalChinese;
        config.appearance.accent = "#3f8f6b".to_string();
        config.general.initial_page = InitialPage::Downloads;
        config.general.default_display_account = DisplayAccount::Launcher;

        write_config(&root, &config).expect("write config");
        let loaded = read_config(&root).expect("read config");
        assert_eq!(
            loaded.appearance.language,
            LanguagePreference::TraditionalChinese
        );
        assert_eq!(loaded.appearance.accent, "#3F8F6B");
        assert_eq!(loaded.general.initial_page, InitialPage::Downloads);
        assert_eq!(
            loaded.general.default_display_account,
            DisplayAccount::Launcher
        );

        let text = fs::read_to_string(config_path(&root)).expect("read toml");
        assert!(text.contains("language = \"zh-Hant\""), "{text}");
        assert!(text.contains("accent = \"#3F8F6B\""), "{text}");
        assert!(text.contains("[general]"), "{text}");
        assert!(text.contains("initial_page = \"downloads\""), "{text}");
        assert!(
            text.contains("default_display_account = \"launcher\""),
            "{text}"
        );

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn invalid_accent_and_language_fall_back_to_defaults() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(
            config_path(&root),
            "[appearance]\nlanguage = \"klingon\"\naccent = \"not-a-colour\"\n",
        )
        .expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.appearance.language, LanguagePreference::System);
        assert_eq!(loaded.appearance.accent, "auto");

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn missing_java_section_defaults_to_auto_download() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(config_path(&root), "[game]\nusername = \"Alex\"\n").expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert!(loaded.java.auto_download);
        assert_eq!(loaded.game.username, "Alex");

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn java_policy_round_trips_through_toml() {
        let root = temp_root();
        let mut config = LauncherConfig::new();
        config.java.auto_download = false;

        write_config(&root, &config).expect("write config");
        let loaded = read_config(&root).expect("read config");
        assert!(!loaded.java.auto_download);

        let text = fs::read_to_string(config_path(&root)).expect("read toml");
        assert!(text.contains("[java]"), "{text}");
        assert!(text.contains("auto_download = false"), "{text}");

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn download_and_network_sections_use_documented_defaults() {
        let config = LauncherConfig::new();

        assert_eq!(config.game.username, "Steve");
        assert_eq!(config.game.memory_mb, 0);
        assert_eq!(config.game.resolution, None);
        assert!(!config.game.fullscreen);
        assert!(config.game.auto_complete_resources);
        assert!(config.java.auto_download);

        assert_eq!(config.download.source, DownloadSource::Auto);
        assert_eq!(config.download.version_source, DownloadSource::Auto);
        assert_eq!(config.download.per_host, 32);
        assert_eq!(config.download.segments, 4);
        assert_eq!(config.download.segment_threshold_mb, 16);
        assert_eq!(config.download.retries, 5);
        assert_eq!(config.download.rate_limit_bytes(), 0);
        assert!(config.download.effective_concurrency() >= 4);
        assert_eq!(config.network.proxy, "auto");
        assert_eq!(config.network.timeout().as_secs(), 10);
    }

    #[test]
    fn parses_download_and_network_overrides() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(
            config_path(&root),
            r#"
[download]
source = "mirror"
version_source = "official"
concurrency = 24
per_host = 8
rate_limit_kib = 4096
segments = 2
segment_threshold_mb = 0
retries = 3

[network]
proxy = "socks5://127.0.0.1:1080"
timeout_secs = 20
"#,
        )
        .expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.download.source, DownloadSource::Mirror);
        assert_eq!(loaded.download.version_source, DownloadSource::Official);
        assert_eq!(loaded.download.effective_concurrency(), 24);
        assert_eq!(loaded.download.effective_segments(), 2);
        assert_eq!(loaded.download.segment_threshold(), 0);
        assert_eq!(loaded.download.rate_limit_bytes(), 4 * 1024 * 1024);
        assert_eq!(loaded.network.proxy, "socks5://127.0.0.1:1080");
        assert_eq!(loaded.network.timeout().as_secs(), 20);

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn clamps_engine_limits_to_supported_ranges() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(
            config_path(&root),
            "[download]\nconcurrency = 4096\nper_host = 0\nretries = 0\nsegments = 99\n",
        )
        .expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.download.concurrency, 128);
        assert_eq!(loaded.download.effective_concurrency(), 128);
        assert_eq!(loaded.download.per_host, 1);
        assert_eq!(loaded.download.retries, 1);
        assert_eq!(loaded.download.effective_segments(), 16);

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn android_section_defaults_are_sane() {
        let config = LauncherConfig::new();
        assert_eq!(config.android.renderer, "gl4es");
        assert_eq!(config.android.gesture_mode, "build");
        assert_eq!(config.android.long_press_action, "attack");
        assert!((config.android.resolution_scale - 1.0).abs() < f32::EPSILON);
        assert!((config.android.mouse_speed - 1.0).abs() < f32::EPSILON);
        assert!(config.android.keep_screen_on);
        assert!(config.android.pack_index_url.is_empty());
    }

    #[test]
    fn android_section_pins_the_renderer_to_gl4es() {
        // A config from a build that exposed Krypton must not keep launching
        // a backend the 0.2.0 APK hides.
        let mut config = AndroidConfig {
            renderer: "KRYPTON".to_string(),
            ..AndroidConfig::default()
        };
        config.normalize();
        assert_eq!(config.renderer, "gl4es");

        let mut config = AndroidConfig {
            renderer: "zink".to_string(),
            ..AndroidConfig::default()
        };
        config.normalize();
        assert_eq!(config.renderer, "gl4es");
    }

    #[test]
    fn android_section_clamps_and_normalizes() {
        let root = temp_root();
        fs::create_dir_all(&root).expect("create root");
        fs::write(
            config_path(&root),
            r#"
[android]
renderer = "ZINK"
resolution_scale = 4.0
mouse_speed = 0.0
cursor_speed = 99.0
gesture_mode = "Fight"
long_press_action = "dance"
runtime_id = "  android-jre17-arm64  "
pack_index_url = "  https://example.invalid/packs.json  "
"#,
        )
        .expect("write config");

        let loaded = read_config(&root).expect("read config");
        assert_eq!(loaded.android.renderer, "gl4es");
        assert_eq!(loaded.android.gesture_mode, "fight");
        assert_eq!(loaded.android.long_press_action, "attack");
        assert!((loaded.android.resolution_scale - 1.0).abs() < f32::EPSILON);
        assert!((loaded.android.mouse_speed - 0.2).abs() < f32::EPSILON);
        assert!((loaded.android.cursor_speed - 3.0).abs() < f32::EPSILON);
        assert_eq!(loaded.android.runtime_id, "android-jre17-arm64");
        assert_eq!(
            loaded.android.pack_index_url,
            "https://example.invalid/packs.json"
        );

        fs::remove_dir_all(root).expect("cleanup");
    }

    #[test]
    fn android_section_rejects_non_finite_numbers() {
        let mut config = AndroidConfig {
            resolution_scale: f32::NAN,
            mouse_speed: f32::INFINITY,
            cursor_speed: f32::NEG_INFINITY,
            ..AndroidConfig::default()
        };
        config.normalize();
        assert!((config.resolution_scale - 1.0).abs() < f32::EPSILON);
        assert!((config.mouse_speed - 1.0).abs() < f32::EPSILON);
        assert!((config.cursor_speed - 1.0).abs() < f32::EPSILON);
    }
}
