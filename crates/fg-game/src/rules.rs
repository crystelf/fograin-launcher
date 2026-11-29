//! `rules` evaluation for libraries and launch arguments (§7.1).
//!
//! The rules format is small but subtle: a rule list where *no* rule matches
//! means "disallowed", and the last matching rule wins. Rules with both `os`
//! and `features` require every condition to match.

use std::{
    collections::{BTreeMap, HashMap},
    sync::{Mutex, OnceLock},
};

use regex::Regex;
use serde::{Deserialize, Serialize};

use fg_java::JavaArch;

/// `action` of a rule.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum RuleAction {
    Allow,
    Disallow,
}

/// How the game is executed.
///
/// Android is not "Linux with a different name": the launcher must select
/// Android-compatible libraries, and a desktop `os.name=linux` rule would pick
/// a `natives-linux` artifact that cannot be loaded there. The platform is
/// therefore part of the rule context rather than inferred from
/// [`std::env::consts::OS`].
///
/// The game JVM itself still sees `os.name=Linux` for mod compatibility; that
/// is a runtime property set by the launch plan, not a rule decision.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum LaunchPlatform {
    #[default]
    Desktop,
    Android,
}

impl LaunchPlatform {
    /// Stable identifier used on the FFI wire.
    #[must_use]
    pub const fn as_str(self) -> &'static str {
        match self {
            Self::Desktop => "desktop",
            Self::Android => "android",
        }
    }

    /// Whether this is the embedded Android runtime.
    #[must_use]
    pub const fn is_android(self) -> bool {
        matches!(self, Self::Android)
    }

    /// Platform of the binary that is running.
    #[must_use]
    pub const fn detect() -> Self {
        if cfg!(target_os = "android") {
            Self::Android
        } else {
            Self::Desktop
        }
    }
}

impl std::fmt::Display for LaunchPlatform {
    fn fmt(&self, formatter: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        formatter.write_str(self.as_str())
    }
}

/// One entry of `libraries[].rules` / `arguments.*[].rules`.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Rule {
    pub action: RuleAction,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub os: Option<OsRule>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub features: Option<BTreeMap<String, bool>>,
}

/// `os` condition of a rule.
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct OsRule {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub name: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub arch: Option<String>,
    /// Legacy regex form, e.g. `^10\\.5\\.\\d$`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub version: Option<String>,
    /// Modern numeric range form, e.g. `{"min":"10.0.17134"}`.
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub version_range: Option<VersionRange>,
}

/// `os.versionRange` from newer snapshots.
#[derive(Debug, Clone, PartialEq, Eq, Default, Serialize, Deserialize)]
pub struct VersionRange {
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub min: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub max: Option<String>,
}

/// Host OS identity used by rule evaluation.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct OsInfo {
    /// Canonical Mojang name: `windows`, `osx` or `linux`.
    pub name: String,
    pub arch: JavaArch,
    pub version: Option<String>,
}

impl OsInfo {
    /// Detects the host. The OS version is best-effort because the rules only
    /// use it for a handful of graphics/heap flags.
    #[must_use]
    pub fn current() -> Self {
        Self {
            name: current_os_name().to_string(),
            arch: JavaArch::host(),
            version: current_os_version(),
        }
    }

    /// Android identity for rule evaluation.
    ///
    /// `api_level` is `Build.VERSION.SDK_INT`; it is the version string
    /// Minecraft's rules are evaluated against on Android. The name is
    /// `android`, so `windows`/`osx`/`linux` rules never match by accident.
    #[must_use]
    pub fn android(api_level: u32, arch: JavaArch) -> Self {
        Self {
            name: "android".to_string(),
            arch,
            version: (api_level > 0).then(|| api_level.to_string()),
        }
    }

    fn matches_name(&self, name: &str) -> bool {
        let name = name.to_ascii_lowercase();
        let host = self.name.to_ascii_lowercase();
        match name.as_str() {
            "osx" | "macos" => host == "osx" || host == "macos",
            other => other == host,
        }
    }

    fn matches_arch(&self, arch: &str) -> bool {
        let expected = JavaArch::parse(arch);
        if expected == JavaArch::Unknown {
            return false;
        }
        // `x86` must not match `x86_64`: 32-bit natives are a real, distinct
        // build, and the launcher must not mix them.
        expected == self.arch
    }
}

/// Feature flags from the launch dialog (§9 item 5).
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Features(pub(crate) BTreeMap<String, bool>);

impl Features {
    #[must_use]
    pub fn new() -> Self {
        Self::default()
    }

    #[must_use]
    pub fn with(mut self, feature: impl Into<String>, enabled: bool) -> Self {
        self.0.insert(feature.into(), enabled);
        self
    }

    #[must_use]
    pub fn is_enabled(&self, feature: &str) -> bool {
        self.0.get(feature).copied().unwrap_or(false)
    }
}

/// Everything a rule can depend on.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RuleContext {
    /// Desktop launches a `java` child; Android embeds the JVM in the app.
    pub platform: LaunchPlatform,
    pub os: OsInfo,
    pub features: Features,
}

impl RuleContext {
    /// Context for the current host with all features disabled.
    #[must_use]
    pub fn current() -> Self {
        Self {
            platform: LaunchPlatform::detect(),
            os: OsInfo::current(),
            features: Features::new(),
        }
    }

    /// Context for an explicitly described host (tests and FFI previews).
    ///
    /// The platform defaults to [`LaunchPlatform::Desktop`] so existing
    /// callers keep the desktop semantics; use [`RuleContext::android`] for
    /// an Android launch or [`RuleContext::with_platform`] to override.
    #[must_use]
    pub fn new(os: OsInfo, features: Features) -> Self {
        Self {
            platform: LaunchPlatform::Desktop,
            os,
            features,
        }
    }

    /// Context for an Android launch with the device ABI and API level.
    #[must_use]
    pub fn android(api_level: u32, arch: JavaArch) -> Self {
        Self {
            platform: LaunchPlatform::Android,
            os: OsInfo::android(api_level, arch),
            features: Features::new(),
        }
    }

    /// Overrides the platform while keeping the OS identity.
    ///
    /// An Android context must not describe a desktop OS, so this is only
    /// meant for tests that preview a desktop plan on an Android build.
    #[must_use]
    pub fn with_platform(mut self, platform: LaunchPlatform) -> Self {
        self.platform = platform;
        self
    }
}

/// Evaluates a rule list.
///
/// An empty list allows the element. Otherwise the element starts disallowed
/// and every matching rule overwrites the decision, so the last match wins.
#[must_use]
pub fn evaluate(rules: &[Rule], context: &RuleContext) -> bool {
    if rules.is_empty() {
        return true;
    }
    let mut allowed = false;
    for rule in rules {
        if rule_matches(rule, context) {
            allowed = rule.action == RuleAction::Allow;
        }
    }
    allowed
}

/// Whether one rule's conditions all match.
#[must_use]
pub fn rule_matches(rule: &Rule, context: &RuleContext) -> bool {
    if let Some(os) = &rule.os
        && !os_matches(os, context)
    {
        return false;
    }
    if let Some(features) = &rule.features {
        for (feature, expected) in features {
            if context.features.is_enabled(feature) != *expected {
                return false;
            }
        }
    }
    true
}

fn os_matches(os: &OsRule, context: &RuleContext) -> bool {
    if let Some(name) = &os.name
        && !context.os.matches_name(name)
    {
        return false;
    }
    if let Some(arch) = &os.arch
        && !context.os.matches_arch(arch)
    {
        return false;
    }
    if let Some(pattern) = &os.version {
        let Some(host) = context.os.version.as_deref() else {
            return false;
        };
        if !regex_matches(pattern, host) {
            return false;
        }
    }
    if let Some(range) = &os.version_range {
        let Some(host) = context.os.version.as_deref() else {
            return false;
        };
        if !range.contains(host) {
            return false;
        }
    }
    true
}

impl VersionRange {
    /// Numeric comparison: `min` inclusive, `max` exclusive.
    #[must_use]
    pub fn contains(&self, version: &str) -> bool {
        let Some(value) = VersionParts::parse(version) else {
            return false;
        };
        if let Some(min) = self.min.as_deref().and_then(VersionParts::parse)
            && value < min
        {
            return false;
        }
        if let Some(max) = self.max.as_deref().and_then(VersionParts::parse)
            && value >= max
        {
            return false;
        }
        true
    }
}

#[derive(Debug, Clone, PartialEq, Eq, PartialOrd, Ord)]
struct VersionParts(Vec<u64>);

impl VersionParts {
    fn parse(value: &str) -> Option<Self> {
        let parts: Vec<u64> = value
            .split(|character: char| !character.is_ascii_digit())
            .filter(|part| !part.is_empty())
            .map(str::parse)
            .collect::<Result<_, _>>()
            .ok()?;
        (!parts.is_empty()).then_some(Self(parts))
    }
}

fn regex_matches(pattern: &str, value: &str) -> bool {
    static CACHE: OnceLock<Mutex<HashMap<String, Option<Regex>>>> = OnceLock::new();
    let cache = CACHE.get_or_init(|| Mutex::new(HashMap::new()));
    if let Ok(mut cache) = cache.lock() {
        let regex = cache
            .entry(pattern.to_string())
            .or_insert_with(|| Regex::new(pattern).ok());
        return regex.as_ref().is_some_and(|regex| regex.is_match(value));
    }
    // A poisoned cache must not break launching: fall back to a direct compile.
    Regex::new(pattern).is_ok_and(|regex| regex.is_match(value))
}

fn current_os_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "windows"
    } else if cfg!(target_os = "macos") {
        "osx"
    } else if cfg!(target_os = "android") {
        // Android reports `target_os = "android"`, not `linux`; keeping the
        // name distinct is what stops `natives-linux` rules from matching.
        "android"
    } else {
        "linux"
    }
}

fn current_os_version() -> Option<String> {
    #[cfg(target_os = "macos")]
    {
        macos_version()
    }
    #[cfg(target_os = "windows")]
    {
        windows_version()
    }
    #[cfg(not(any(target_os = "macos", target_os = "windows")))]
    {
        None
    }
}

#[cfg(target_os = "macos")]
fn macos_version() -> Option<String> {
    // Rules are evaluated for every version row and install plan; `sw_vers`
    // does not change during the process, so run it once.
    static VERSION: std::sync::OnceLock<Option<String>> = std::sync::OnceLock::new();
    VERSION
        .get_or_init(|| {
            let output = std::process::Command::new("sw_vers")
                .arg("-productVersion")
                .output()
                .ok()?;
            let version = String::from_utf8_lossy(&output.stdout).trim().to_string();
            (!version.is_empty()).then_some(version)
        })
        .clone()
}

#[cfg(target_os = "windows")]
fn windows_version() -> Option<String> {
    use std::os::windows::process::CommandExt;

    // Rules are evaluated for every version row and install plan; caching the
    // answer avoids spawning one hidden `cmd.exe` per evaluation.
    static VERSION: std::sync::OnceLock<Option<String>> = std::sync::OnceLock::new();
    VERSION
        .get_or_init(|| {
            // `ver` prints "[Version 10.0.22631.3737]".
            let mut command = std::process::Command::new("cmd");
            command.args(["/C", "ver"]);
            // CREATE_NO_WINDOW: the GUI launcher must not flash a black
            // console while the version list or an install is being prepared.
            command.creation_flags(fg_core::CREATE_NO_WINDOW);
            let output = command.output().ok()?;
            let text = String::from_utf8_lossy(&output.stdout);
            parse_windows_version(&text)
        })
        .clone()
}

/// Extracts `10.0.22631.3737` from `cmd /c ver`.
///
/// `ver` is localized (`[版本 10.0.19045.3803]` on Chinese Windows), so looking
/// for the English word "Version" misses real installations. The first
/// digit-and-dot token in the banner is the version on every locale.
#[cfg(any(target_os = "windows", test))]
fn parse_windows_version(text: &str) -> Option<String> {
    text.split(|character: char| character != '.' && !character.is_ascii_digit())
        .map(|token| token.trim_matches('.'))
        .find(|token| {
            token.split('.').count() >= 2
                && token.chars().next().is_some_and(|c| c.is_ascii_digit())
        })
        .map(ToString::to_string)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_windows_version_banner_in_any_locale() {
        assert_eq!(
            parse_windows_version("Microsoft Windows [Version 10.0.22631.3737]").as_deref(),
            Some("10.0.22631.3737")
        );
        assert_eq!(
            parse_windows_version("Microsoft Windows [版本 10.0.19045.3803]").as_deref(),
            Some("10.0.19045.3803")
        );
        assert_eq!(parse_windows_version("no version here"), None);
    }

    fn context(name: &str, arch: JavaArch, version: &str) -> RuleContext {
        RuleContext::new(
            OsInfo {
                name: name.to_string(),
                arch,
                version: Some(version.to_string()),
            },
            Features::new(),
        )
    }

    fn rule(action: RuleAction) -> Rule {
        Rule {
            action,
            os: None,
            features: None,
        }
    }

    #[test]
    fn empty_rules_allow() {
        assert!(evaluate(&[], &context("osx", JavaArch::Arm64, "15.1")));
    }

    #[test]
    fn no_matching_rule_disallows() {
        let rules = vec![Rule {
            action: RuleAction::Allow,
            os: Some(OsRule {
                name: Some("linux".into()),
                ..OsRule::default()
            }),
            features: None,
        }];
        assert!(!evaluate(&rules, &context("osx", JavaArch::Arm64, "15.1")));
    }

    #[test]
    fn last_matching_rule_wins() {
        let rules = vec![
            rule(RuleAction::Allow),
            Rule {
                action: RuleAction::Disallow,
                os: Some(OsRule {
                    name: Some("osx".into()),
                    version: Some(r"^10\.5\.\d$".into()),
                    ..OsRule::default()
                }),
                features: None,
            },
        ];
        assert!(evaluate(&rules, &context("osx", JavaArch::Arm64, "15.1")));
        assert!(!evaluate(
            &rules,
            &context("osx", JavaArch::X86_64, "10.5.8")
        ));
    }

    #[test]
    fn features_must_match_exactly() {
        let rules = vec![Rule {
            action: RuleAction::Allow,
            os: None,
            features: Some(BTreeMap::from([("has_custom_resolution".into(), true)])),
        }];
        let mut context = context("osx", JavaArch::Arm64, "15.1");
        assert!(!evaluate(&rules, &context));
        context.features = Features::new().with("has_custom_resolution", true);
        assert!(evaluate(&rules, &context));
    }

    #[test]
    fn arm64_and_x86_do_not_match_each_other() {
        let rule = Rule {
            action: RuleAction::Allow,
            os: Some(OsRule {
                arch: Some("x86".into()),
                ..OsRule::default()
            }),
            features: None,
        };
        assert!(!evaluate(
            std::slice::from_ref(&rule),
            &context("windows", JavaArch::X86_64, "10.0.22631")
        ));
        assert!(evaluate(
            std::slice::from_ref(&rule),
            &context("windows", JavaArch::X86, "10.0.22631")
        ));
    }

    #[test]
    fn version_range_is_min_inclusive_max_exclusive() {
        let range = VersionRange {
            min: Some("10.0.17134".into()),
            max: Some("10.0.22000".into()),
        };
        assert!(range.contains("10.0.17134"));
        assert!(range.contains("10.0.19045.1"));
        assert!(!range.contains("10.0.22000"));
        assert!(!range.contains("10.0.10000"));
        assert!(!range.contains("not-a-version"));
    }

    #[test]
    fn parses_real_snapshot_version_range_rule() {
        let json = r#"{
            "action": "allow",
            "os": {"name": "windows", "versionRange": {"min": "10.0.17134"}}
        }"#;
        let rule: Rule = serde_json::from_str(json).expect("rule");
        assert_eq!(
            rule.os.expect("os").version_range,
            Some(VersionRange {
                min: Some("10.0.17134".into()),
                max: None
            })
        );
    }

    fn android_rule(field: impl FnOnce(&mut OsRule)) -> Rule {
        let mut os = OsRule::default();
        field(&mut os);
        Rule {
            action: RuleAction::Allow,
            os: Some(os),
            features: None,
        }
    }

    #[test]
    fn android_does_not_match_a_linux_rule() {
        let rule = android_rule(|os| os.name = Some("linux".into()));
        let context = RuleContext::android(34, JavaArch::Arm64);
        assert_eq!(context.os.name, "android");
        assert!(!evaluate(std::slice::from_ref(&rule), &context));
    }

    #[test]
    fn android_rules_match_and_carry_the_api_level() {
        let rule = android_rule(|os| os.name = Some("android".into()));
        let context = RuleContext::android(34, JavaArch::Arm64);
        assert!(evaluate(std::slice::from_ref(&rule), &context));
        assert_eq!(context.os.version.as_deref(), Some("34"));
        // An unknown API level must not be turned into a version string: a
        // `versionRange` rule would otherwise match `0`.
        assert!(
            RuleContext::android(0, JavaArch::Arm64)
                .os
                .version
                .is_none()
        );
    }

    #[test]
    fn android_arch_rules_follow_the_device_abi() {
        let arm64 = android_rule(|os| os.arch = Some("arm64".into()));
        assert!(evaluate(
            std::slice::from_ref(&arm64),
            &RuleContext::android(34, JavaArch::Arm64)
        ));
        assert!(!evaluate(
            std::slice::from_ref(&arm64),
            &RuleContext::android(34, JavaArch::X86_64)
        ));

        let x86_64 = android_rule(|os| os.arch = Some("x86_64".into()));
        assert!(evaluate(
            std::slice::from_ref(&x86_64),
            &RuleContext::android(34, JavaArch::X86_64)
        ));
        // `x86` and `x86_64` are distinct native builds.
        assert!(!evaluate(
            std::slice::from_ref(&x86_64),
            &RuleContext::android(34, JavaArch::X86)
        ));
    }

    #[test]
    fn desktop_context_keeps_its_platform() {
        let context = RuleContext::new(
            OsInfo {
                name: "linux".into(),
                arch: JavaArch::X86_64,
                version: None,
            },
            Features::new(),
        );
        assert_eq!(context.platform, LaunchPlatform::Desktop);
        assert_eq!(
            LaunchPlatform::detect(),
            if cfg!(target_os = "android") {
                LaunchPlatform::Android
            } else {
                LaunchPlatform::Desktop
            }
        );
        assert_eq!(LaunchPlatform::Android.to_string(), "android");
    }
}
