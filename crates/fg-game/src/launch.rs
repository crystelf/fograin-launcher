//! Launch argument construction, natives extraction and process management
//! (§9).
//!
//! [`LaunchPlan::build`] is pure with respect to the network: everything it
//! needs must already be installed. That makes the command preview (`--dry-run`)
//! safe in CI and keeps launch fast. Process spawning and log streaming are in
//! [`GameProcess`].

use std::{
    collections::{BTreeMap, HashMap, HashSet},
    fmt, fs,
    io::Write as _,
    path::{Path, PathBuf},
    process::Stdio,
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, Ordering},
    },
    time::{Duration, Instant},
};

use fg_auth::AuthSession;
use fg_core::{Error, ErrorKind, Result};
use fg_java::{JavaArch, JavaRuntime};
use fg_net::Url;
use serde::Serialize;
use sha1::{Digest, Sha1};
use tokio::{
    io::{AsyncBufReadExt, BufReader},
    process::Child,
    sync::broadcast,
    task::JoinHandle,
};
use tracing::warn;
use zip::{ZipArchive, ZipWriter, write::SimpleFileOptions};

use crate::install::{LOG4J_FIX_FILE, LOG4J_FIX_XML, needs_log4j_fix};
use crate::instance::Instance;
use crate::layout::{Layout, write_atomic};
use crate::rules::{Features, LaunchPlatform, RuleContext};
use crate::version::{AssetIndex, LibraryKind, ResolvedLibrary, ResolvedVersion};

/// Default argument preview: `Fograin` appears in `-Dminecraft.launcher.brand`.
pub const LAUNCHER_NAME: &str = "Fograin";
/// Classpath separator for the host.
pub const CLASSPATH_SEPARATOR: &str = if cfg!(target_os = "windows") {
    ";"
} else {
    ":"
};

/// Build options that are not part of `instance.toml`.
#[derive(Debug, Clone)]
pub struct LaunchOptions {
    pub launcher_name: String,
    pub launcher_version: String,
    pub demo: bool,
    /// Extra JVM arguments appended after the instance's own.
    pub extra_jvm_args: Vec<String>,
    /// Overrides the rule context; tests use it to preview other platforms.
    pub rule_context: Option<RuleContext>,
    /// Forces the argfile/pathing-jar path regardless of the host limit.
    pub force_argfile: bool,
    /// Command-line byte limit; defaults to 32767 on Windows and unlimited
    /// elsewhere.
    pub command_length_limit: Option<usize>,
}

impl Default for LaunchOptions {
    fn default() -> Self {
        Self {
            launcher_name: LAUNCHER_NAME.to_string(),
            launcher_version: env!("CARGO_PKG_VERSION").to_string(),
            demo: false,
            extra_jvm_args: Vec::new(),
            rule_context: None,
            force_argfile: false,
            command_length_limit: None,
        }
    }
}

/// Renderer ids the Android runtime implements (`[android] renderer`).
///
/// Only [`DEFAULT_ANDROID_RENDERER`] is exposed in 0.2.0; the other ids stay
/// listed so their environment mapping remains documented for a later release.
pub const ANDROID_RENDERERS: &[&str] = &["krypton", "gl4es", "zink"];

pub use fg_core::DEFAULT_ANDROID_RENDERER;

/// Normalizes a renderer id to the backend this release ships.
///
/// 0.2.0 exposes GL4ES only. Krypton and Zink stay implemented in
/// [`renderer_environment`] but are hidden until they pass device validation,
/// so every request is pinned here rather than merely defaulted.
///
/// TODO(android): re-enable Krypton and Vulkan (Zink) by matching on the id
/// again after both pass device validation; update the Android settings page
/// and `GameCapabilities` in the same change.
#[must_use]
pub fn normalize_renderer(_value: &str) -> &'static str {
    DEFAULT_ANDROID_RENDERER
}

/// Desktop GL library and EGL library names for a renderer.
///
/// LWJGL loads the OpenGL entry points from `org.lwjgl.opengl.libname` and EGL
/// from `org.lwjgl.egl.libname`; the names must match the `.so` files the
/// runtime dependency script installs.
fn renderer_libraries(renderer: &str) -> (&'static str, &'static str) {
    match normalize_renderer(renderer) {
        // Zink exposes desktop GL through Mesa's EGL. LWJGL resolves the GL
        // entry points through the tiny glX shim, which forwards to Mesa's
        // `eglGetProcAddress`.
        "zink" => ("libfograin_glshim.so", "libEGL_mesa.so"),
        // Pojav owns the EGL context; LWJGL loads the wrapper directly so
        // `GLCapabilities` sees the renderer.
        "gl4es" => ("libgl4es.so", "libEGL.so"),
        _ => ("libng_gl4es.so", "libEGL.so"),
    }
}

/// Environment variables that select the renderer inside the embedded JVM.
///
/// 0.2.0 pins GL4ES, so the Krypton/Zink branches below are dormant but kept
/// for when those backends are validated and exposed again; the variables are
/// read by the GLFW/EGL stubs and never enter the cross-platform configuration.
///
/// `native_library_dir` and `game_dir` are Android paths the renderer needs
/// (the Turnip ICD JSON and Mesa's shader cache); the function stays pure for
/// tests by taking them as parameters.
#[must_use]
pub fn renderer_environment(
    renderer: &str,
    native_library_dir: &Path,
    game_dir: &Path,
) -> BTreeMap<String, String> {
    let renderer = normalize_renderer(renderer);
    let mut env = BTreeMap::new();
    env.insert("FOGRAIN_RENDERER".to_string(), renderer.to_string());
    // Pojav renderer selection and native directory lookup.
    env.insert(
        "POJAV_NATIVEDIR".to_string(),
        native_library_dir.display().to_string(),
    );
    match renderer {
        "gl4es" => {
            // Fograin's GLFW backend creates a GLES3 context; GL4ES' ES3
            // shader path is required for Minecraft 1.20's GLSL 150 shaders.
            env.insert("LIBGL_ES".to_string(), "3".to_string());
            env.insert("LIBGL_GL".to_string(), "31".to_string());
            env.insert("LIBGL_MIPMAP".to_string(), "3".to_string());
            env.insert("LIBGL_NORMALIZE".to_string(), "1".to_string());
            // GLSL ES 3 rejects the int/float `min`/`max` overloads GL4ES
            // injects for ES2; Minecraft's 1.20 shaders do not need them.
            env.insert("LIBGL_NOINTOVLHACK".to_string(), "1".to_string());
            env.insert("LIBGL_NOERROR".to_string(), "1".to_string());
            env.insert("FOGRAIN_EGL_LIB".to_string(), "libEGL.so".to_string());
            env.insert("FOGRAIN_GL_LIB".to_string(), "libgl4es.so".to_string());
            env.insert("POJAV_RENDERER".to_string(), "opengles3".to_string());
            env.insert("POJAVEXEC_EGL".to_string(), "libEGL.so".to_string());
        }
        "zink" => {
            // Mesa's kopper/Zink EGL needs a Vulkan ICD. The APK ships Turnip
            // and points the loader at it explicitly; the JSON lives in the
            // writable game temp directory because the APK native directory
            // is read-only.
            let icd = game_dir.join("tmp").join("vulkan_freedreno.json");
            let _ = std::fs::create_dir_all(game_dir.join("tmp"));
            let json = format!(
                "{{\"file_format_version\":\"1.0.0\",\"ICD\":{{\"library_path\":\"{}\",\"api_version\":\"1.3.0\"}}}}",
                native_library_dir.join("libvulkan_freedreno.so").display()
            );
            if std::fs::write(&icd, json).is_ok() {
                let icd = icd.display().to_string();
                env.insert("VK_ICD_FILENAMES".to_string(), icd.clone());
                env.insert("VK_DRIVER_FILES".to_string(), icd);
            }
            env.insert(
                "MESA_LOADER_DRIVER_OVERRIDE".to_string(),
                "zink".to_string(),
            );
            env.insert("GALLIUM_DRIVER".to_string(), "zink".to_string());
            env.insert("MESA_GL_VERSION_OVERRIDE".to_string(), "4.6".to_string());
            env.insert("MESA_GLSL_VERSION_OVERRIDE".to_string(), "460".to_string());
            env.insert(
                "MESA_GLSL_CACHE_DIR".to_string(),
                game_dir.join("cache").display().to_string(),
            );
            env.insert("force_glsl_extensions_warn".to_string(), "true".to_string());
            env.insert(
                "allow_higher_compat_version".to_string(),
                "true".to_string(),
            );
            env.insert(
                "allow_glsl_extension_directive_midshader".to_string(),
                "true".to_string(),
            );
            // Zink's GLR is loaded from the APK native directory; the EGL
            // shim (`libfograin_glshim`) reads the same value.
            env.insert("FOGRAIN_EGL_LIB".to_string(), "libEGL_mesa.so".to_string());
            // `opengles3_desktopgl*` makes Pojav bind `EGL_OPENGL_API` and
            // create a desktop-GL context on Mesa's EGL (the kopper path);
            // the GL entry points come from the glX shim.
            env.insert(
                "POJAV_RENDERER".to_string(),
                "opengles3_desktopgl_zink_kopper".to_string(),
            );
            env.insert("POJAVEXEC_EGL".to_string(), "libEGL_mesa.so".to_string());
            env.insert(
                "DRIVER_PATH".to_string(),
                native_library_dir.display().to_string(),
            );
            env.insert(
                "DRIVER_LIB".to_string(),
                "libvulkan_freedreno.so".to_string(),
            );
        }
        _ => {
            // Krypton needs its SPIRV-Cross helper loaded through gl4es'
            // `DLOPEN` hook, and the same ES3/normalization switches as the
            // GL4ES build it descends from.
            env.insert("LIBGL_USE_MC_COLOR".to_string(), "1".to_string());
            env.insert("LIBGL_ES".to_string(), "3".to_string());
            env.insert("LIBGL_GL".to_string(), "31".to_string());
            env.insert("LIBGL_NORMALIZE".to_string(), "1".to_string());
            env.insert("LIBGL_NOINTOVLHACK".to_string(), "1".to_string());
            env.insert("LIBGL_NOERROR".to_string(), "1".to_string());
            env.insert("FOGRAIN_EGL_LIB".to_string(), "libEGL.so".to_string());
            env.insert("FOGRAIN_GL_LIB".to_string(), "libng_gl4es.so".to_string());
            env.insert("POJAV_RENDERER".to_string(), "opengles3".to_string());
            env.insert("POJAVEXEC_EGL".to_string(), "libEGL.so".to_string());
        }
    }
    env
}

/// Everything the Android host needs that `instance.toml` cannot describe.
///
/// The Rust core still resolves the version, libraries and account; only the
/// execution model differs (embedded JVM instead of a `java` child).
#[derive(Debug, Clone)]
pub struct AndroidLaunchOptions {
    /// Device ABI; selects rules and the runtime pack.
    pub arch: JavaArch,
    /// `Build.VERSION.SDK_INT`; `0` when the caller cannot read it.
    pub api_level: u32,
    /// `[android] renderer` id; normalized by [`normalize_renderer`].
    pub renderer: String,
    /// Extra classpath entries provided by `:android-runtime`
    /// (`lwjgl-android.jar`, authlib-injector, …), in load order.
    pub extra_classpath: Vec<PathBuf>,
    /// Native library directory of the runtime (EGL/GLES/LWJGL stubs).
    pub native_library_dir: PathBuf,
    /// Runtime home (`lib/`, `release`, modules).
    pub java_home: PathBuf,
    /// `libjvm.so`; required because the JVM is embedded, not spawned.
    pub jvm_library: PathBuf,
    /// `libjli.so`; the native launcher falls back to JNI when absent.
    pub jli_library: Option<PathBuf>,
    /// Log file the native launcher appends to.
    pub log_file: PathBuf,
}

impl AndroidLaunchOptions {
    /// Rejects a plan that could only fail inside `dlopen`.
    fn validate(&self) -> Result<()> {
        if self.java_home.as_os_str().is_empty() || !self.java_home.is_dir() {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.java_home",
                self.java_home.display().to_string(),
            ));
        }
        if self.jvm_library.as_os_str().is_empty() || !self.jvm_library.is_file() {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.jvm_library",
                self.jvm_library.display().to_string(),
            ));
        }
        if !self.native_library_dir.is_dir() {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.native_library",
                self.native_library_dir.display().to_string(),
            ));
        }
        if let Some(missing) = self.extra_classpath.iter().find(|path| !path.is_file()) {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.incomplete",
                format!("Android runtime jar: {}", missing.display()),
            ));
        }
        Ok(())
    }
}

/// Which execution model a plan is built for.
#[derive(Clone, Copy)]
enum PlanTarget<'a> {
    Desktop(&'a JavaRuntime),
    Android(&'a AndroidLaunchOptions),
}

/// A fully resolved command, ready to spawn, hand to the embedded JVM or
/// preview.
///
/// Desktop plans own a `program` and a complete `args` vector. Android plans
/// leave `program` empty: the runtime module calls `JLI_Launch` with
/// `jvm_args + main_class + game_args` inside the app process.
#[derive(Clone)]
pub struct LaunchPlan {
    /// Desktop process model or embedded Android runtime.
    pub platform: LaunchPlatform,
    pub instance_id: String,
    /// Runtime home (`bin/java` on desktop, `lib/` on Android).
    pub java_home: PathBuf,
    /// Android: `lib/server/libjvm.so`.
    pub jvm_library: Option<PathBuf>,
    /// Android: `lib/libjli.so`.
    pub jli_library: Option<PathBuf>,
    /// Desktop: `bin/java`; `None` on Android.
    pub program: Option<PathBuf>,
    /// Exact process argv. On Android this is the argv `JLI_Launch` expects.
    pub args: Vec<String>,
    /// JVM options before the main class; the Android host passes them to
    /// `JLI_Launch` separately from [`LaunchPlan::game_args`].
    pub jvm_args: Vec<String>,
    pub main_class: String,
    /// Game arguments after the main class.
    pub game_args: Vec<String>,
    pub cwd: PathBuf,
    pub env: BTreeMap<String, String>,
    pub classpath: Vec<PathBuf>,
    pub natives_dir: PathBuf,
    pub game_dir: PathBuf,
    pub assets_dir: PathBuf,
    pub asset_index: Option<String>,
    pub log_config: Option<PathBuf>,
    /// File the Android native launcher appends the game log to.
    pub log_file: PathBuf,
    pub argfile: Option<PathBuf>,
    pub pathing_jar: Option<PathBuf>,
    pub features: BTreeMap<String, bool>,
    /// Android renderer id; `None` on desktop.
    pub renderer: Option<String>,
}

/// Arguments whose following value must never reach a log or a crash report.
const SECRET_GAME_ARGUMENTS: &[&str] = &["--accessToken", "--clientId", "--xuid"];

impl fmt::Debug for LaunchPlan {
    /// Redacts account tokens; a `Debug` print ends up in logs and diagnostics
    /// bundles, which must not contain credentials.
    fn fmt(&self, formatter: &mut fmt::Formatter<'_>) -> fmt::Result {
        formatter
            .debug_struct("LaunchPlan")
            .field("platform", &self.platform)
            .field("instance_id", &self.instance_id)
            .field("java_home", &self.java_home)
            .field("program", &self.program)
            .field("jvm_args", &self.jvm_args)
            .field("main_class", &self.main_class)
            .field("game_args", &redact_arguments(&self.game_args))
            .field("classpath", &self.classpath)
            .field("natives_dir", &self.natives_dir)
            .field("log_file", &self.log_file)
            .field("renderer", &self.renderer)
            .finish_non_exhaustive()
    }
}

/// Replaces the value of every secret-bearing argument with `***`.
///
/// The comparison is case-sensitive because Minecraft's argument parser is.
#[must_use]
pub fn redact_arguments(arguments: &[String]) -> Vec<String> {
    let mut redacted = Vec::with_capacity(arguments.len());
    let mut hide_next = false;
    for argument in arguments {
        if hide_next {
            redacted.push("***".to_string());
            hide_next = false;
            continue;
        }
        hide_next = SECRET_GAME_ARGUMENTS.contains(&argument.as_str());
        redacted.push(argument.clone());
    }
    redacted
}

/// Serialized shape of [`LaunchPlan`] for `launch.plan`.
///
/// The account token is part of `gameArgs` because `JLI_Launch` needs it; the
/// JSON crosses only the in-process JNI bridge and is never written to logs.
/// [`fmt::Debug`] and [`LaunchPlan::display`] are redacted.
#[derive(Debug, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct LaunchPlanWire<'a> {
    pub schema: u32,
    pub platform: &'static str,
    pub instance_id: &'a str,
    pub java_home: String,
    pub jvm_library: Option<String>,
    pub jli_library: Option<String>,
    pub program: Option<String>,
    pub jvm_args: &'a [String],
    pub main_class: &'a str,
    pub game_args: Vec<String>,
    pub env: &'a BTreeMap<String, String>,
    pub classpath: Vec<String>,
    pub natives_dir: String,
    pub assets_dir: String,
    pub game_dir: String,
    pub log_file: String,
    pub renderer: Option<&'a str>,
}

impl LaunchPlan {
    /// Schema version of [`LaunchPlanWire`].
    pub const WIRE_SCHEMA: u32 = 1;

    /// Serializes the plan for the Android host.
    #[must_use]
    pub fn wire(&self) -> LaunchPlanWire<'_> {
        LaunchPlanWire {
            schema: Self::WIRE_SCHEMA,
            platform: self.platform.as_str(),
            instance_id: &self.instance_id,
            java_home: self.java_home.display().to_string(),
            jvm_library: self
                .jvm_library
                .as_ref()
                .map(|path| path.display().to_string()),
            jli_library: self
                .jli_library
                .as_ref()
                .map(|path| path.display().to_string()),
            program: self.program.as_ref().map(|path| path.display().to_string()),
            jvm_args: &self.jvm_args,
            main_class: &self.main_class,
            // The raw token is required by the game; redaction applies to
            // logs and `Debug`, not to the plan the host consumes.
            game_args: self.game_args.clone(),
            env: &self.env,
            classpath: self
                .classpath
                .iter()
                .map(|path| path.display().to_string())
                .collect(),
            natives_dir: self.natives_dir.display().to_string(),
            assets_dir: self.assets_dir.display().to_string(),
            game_dir: self.game_dir.display().to_string(),
            log_file: self.log_file.display().to_string(),
            renderer: self.renderer.as_deref(),
        }
    }
}

impl LaunchPlan {
    /// Builds the desktop launch command.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::NotFound`] when the version is not installed,
    /// [`ErrorKind::InvalidInput`] for unsupported Java/command combinations
    /// and I/O errors while extracting natives or writing an argfile.
    pub fn build(
        layout: &Layout,
        instance: &Instance,
        resolved: &ResolvedVersion,
        java: &JavaRuntime,
        account: &AuthSession,
        options: &LaunchOptions,
    ) -> Result<Self> {
        let context = options
            .rule_context
            .clone()
            .unwrap_or_else(RuleContext::current);
        Self::build_with(
            layout,
            instance,
            resolved,
            account,
            options,
            context,
            PlanTarget::Desktop(java),
        )
    }

    /// Builds an Android plan without spawning anything.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::NotFound`] when the version, Java runtime or a
    /// runtime jar is missing, and [`ErrorKind::InvalidInput`] for an invalid
    /// plan.
    pub fn build_android(
        layout: &Layout,
        instance: &Instance,
        resolved: &ResolvedVersion,
        account: &AuthSession,
        options: &LaunchOptions,
        android: &AndroidLaunchOptions,
    ) -> Result<Self> {
        android.validate()?;
        let context = options
            .rule_context
            .clone()
            .unwrap_or_else(|| RuleContext::android(android.api_level, android.arch));
        Self::build_with(
            layout,
            instance,
            resolved,
            account,
            options,
            context,
            PlanTarget::Android(android),
        )
    }

    fn build_with(
        layout: &Layout,
        instance: &Instance,
        resolved: &ResolvedVersion,
        account: &AuthSession,
        options: &LaunchOptions,
        context: RuleContext,
        target: PlanTarget<'_>,
    ) -> Result<Self> {
        // Loader plans may generate client jars (Forge processors, OptiFine
        // patcher) that are not part of `version.json`'s classpath.
        verify_installed(layout, resolved, &context)?;
        let resolved_libraries = resolved.libraries_for(&context)?;
        if let PlanTarget::Desktop(java) = target
            && context.os.name == "osx"
            && context.os.arch == JavaArch::Arm64
            && java.arch == JavaArch::Arm64
            && needs_x86_64_java(&resolved.base_id)
            && resolved_libraries
                .iter()
                .any(|library| matches!(library.kind, LibraryKind::Native { .. }))
        {
            return Err(Error::with_detail(
                ErrorKind::Unsupported,
                "error.launch.arm64_natives",
                format!(
                    "{} ships only x86_64 LWJGL natives; enable [java] auto_download or use an x86_64 Java 8 under Rosetta",
                    resolved.base_id
                ),
            ));
        }
        let classpath_libraries = resolved.classpath_libraries(&resolved_libraries);

        let client_jar = client_jar_path(layout, resolved);
        require_file(&client_jar, "error.launch.client_missing")?;

        let mut classpath: Vec<PathBuf> = classpath_libraries
            .iter()
            .map(|library| layout.libraries().join(&library.artifact.path))
            .collect();
        // The Android runtime supplies the LWJGL build; it must load before
        // the client jar so the stub classes win.
        if let PlanTarget::Android(android) = target {
            classpath.extend(android.extra_classpath.iter().cloned());
        }
        classpath.push(client_jar.clone());
        let missing: Vec<&PathBuf> = classpath.iter().filter(|path| !path.is_file()).collect();
        if !missing.is_empty() {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.incomplete",
                format!(
                    "{} missing file(s), first: {}",
                    missing.len(),
                    missing[0].display()
                ),
            ));
        }
        let classpath_string = join_classpath(&classpath);

        let game_dir = instance.game_dir(layout);
        // A fresh Android instance starts with mobile-friendly graphics
        // settings. The values are applied once per instance; edits made in
        // the game's options screen afterwards win.
        if let PlanTarget::Android(_) = target {
            crate::options::apply_android_defaults_for_launch(&game_dir);
        }
        // Android natives are shipped by the runtime module, not extracted from
        // the version json; the directory is the effective library path.
        let natives_dir = match target {
            PlanTarget::Desktop(_) => layout.natives(&instance.id),
            PlanTarget::Android(android) => android.native_library_dir.clone(),
        };
        if let PlanTarget::Desktop(_) = target {
            prepare_natives(
                layout,
                resolved,
                &resolved_libraries,
                context.os.arch,
                &natives_dir,
            )?;
        }

        let asset_index = resolved.asset_index().cloned();
        if let Some(index) = &asset_index {
            prepare_legacy_assets(layout, instance, index)?;
        }

        let features = Features::new()
            .with("has_custom_resolution", instance.resolution().is_some())
            .with("is_demo_user", options.demo)
            .with("has_quick_plays_support", false)
            .with("is_quick_play_singleplayer", false)
            .with("is_quick_play_multiplayer", false)
            .with("is_quick_play_realms", false);
        let argument_context = RuleContext::new(context.os.clone(), features.clone());

        let mut placeholders = Placeholders::new();
        placeholders.insert("auth_player_name", account.name());
        placeholders.insert("auth_uuid", account.uuid_hex());
        placeholders.insert("auth_access_token", account.access_token());
        placeholders.insert("auth_session", account.session());
        placeholders.insert("user_type", account.user_type().as_str());
        placeholders.insert("user_properties", account.user_properties());
        placeholders.insert("clientid", "");
        placeholders.insert("auth_xuid", "");
        placeholders.insert("version_name", resolved.id.clone());
        placeholders.insert(
            "version_type",
            resolved
                .raw
                .version_type
                .clone()
                .unwrap_or_else(|| "release".to_string()),
        );
        placeholders.insert("game_directory", game_dir.display().to_string());
        placeholders.insert("game_dir", game_dir.display().to_string());
        placeholders.insert("assets_root", layout.assets().display().to_string());
        placeholders.insert(
            "assets_index_name",
            asset_index.as_ref().map_or_else(
                || resolved.raw.assets.clone().unwrap_or_default(),
                |index| index.id.clone(),
            ),
        );
        placeholders.insert(
            "game_assets",
            game_assets_dir(layout, instance, asset_index.as_ref())
                .display()
                .to_string(),
        );
        placeholders.insert("natives_directory", natives_dir.display().to_string());
        placeholders.insert("classpath", classpath_string.clone());
        placeholders.insert("classpath_separator", CLASSPATH_SEPARATOR.to_string());
        placeholders.insert(
            "library_directory",
            layout.libraries().display().to_string(),
        );
        placeholders.insert("launcher_name", options.launcher_name.clone());
        placeholders.insert("launcher_version", options.launcher_version.clone());
        if let Some((width, height)) = instance.resolution() {
            placeholders.insert("resolution_width", width.to_string());
            placeholders.insert("resolution_height", height.to_string());
        }
        placeholders.insert("quickPlayPath", "");
        placeholders.insert("quickPlaySingleplayer", "");
        placeholders.insert("quickPlayMultiplayer", "");
        placeholders.insert("quickPlayRealms", "");

        let mut jvm_args = vec![
            format!("-Xmx{}M", instance.memory_mb()),
            format!("-Xms{}M", instance.memory_mb().min(2048)),
            "-Dfile.encoding=UTF-8".to_string(),
            "-Dstdout.encoding=UTF-8".to_string(),
            "-Dstderr.encoding=UTF-8".to_string(),
            "-Dlog4j2.formatMsgNoLookups=true".to_string(),
            format!("-Dminecraft.launcher.brand={}", options.launcher_name),
            format!("-Dminecraft.launcher.version={}", options.launcher_version),
        ];

        let default_jvm: Vec<String> = resolved
            .default_user_jvm_arguments(&argument_context)
            .into_iter()
            .map(|argument| placeholders.substitute(&argument))
            .collect();
        let mut version_jvm: Vec<String> = resolved
            .jvm_arguments(&argument_context)
            .into_iter()
            .map(|argument| placeholders.substitute(&argument))
            .collect();

        let java_home = match target {
            PlanTarget::Desktop(java) => java.home.clone(),
            PlanTarget::Android(android) => android.java_home.clone(),
        };
        let mut env = BTreeMap::new();
        let renderer = match target {
            PlanTarget::Desktop(_) => {
                if !has_flag(&version_jvm, "-Djava.library.path") {
                    // `System.loadLibrary` (used by the javaagent and by JNA)
                    // searches `java.library.path`, not `LD_LIBRARY_PATH`.
                    jvm_args.push(format!(
                        "-Djava.library.path={}",
                        join_classpath(&[
                            natives_dir.clone(),
                            java_home.join("lib"),
                            java_home.join("lib").join("server"),
                        ])
                    ));
                }
                None
            }
            PlanTarget::Android(android) => {
                // Version-json paths point at desktop natives; drop them and
                // point the JVM at the runtime's Android libraries instead.
                version_jvm.retain(|argument| {
                    !argument.starts_with("-Djava.library.path=")
                        && !argument.starts_with("-Dorg.lwjgl.librarypath=")
                        && !argument.starts_with("-Dorg.lwjgl.opengl.libname=")
                        && !argument.starts_with("-Dorg.lwjgl.egl.libname=")
                        // The version JSON points these at the native
                        // directory, which is read-only on Android. They come
                        // after our overrides in the final argv, so remove
                        // them here instead of relying on last-wins.
                        && !argument.starts_with("-Djna.tmpdir=")
                        && !argument.starts_with("-Djava.io.tmpdir=")
                        && !argument.starts_with("-Dorg.lwjgl.system.SharedLibraryExtractPath=")
                        && !argument.starts_with("-Dio.netty.native.workdir=")
                });
                let (gl_library, egl_library) = renderer_libraries(&android.renderer);
                // `System.loadLibrary` (used by the javaagent and by JNA)
                // searches `java.library.path`, not `LD_LIBRARY_PATH`.
                let java_libraries = join_classpath(&[
                    natives_dir.clone(),
                    java_home.join("lib"),
                    java_home.join("lib").join("server"),
                ]);
                jvm_args.push(format!("-Djava.library.path={java_libraries}"));
                // Mod compatibility: the game still sees a Linux JVM. This
                // is a runtime property, not a rule decision.
                jvm_args.push("-Dos.name=Linux".to_string());
                jvm_args.push(format!("-Dos.version=Android-{}", android.api_level));
                jvm_args.push("-Djava.awt.headless=true".to_string());
                jvm_args.push(format!("-Duser.home={}", game_dir.display()));
                jvm_args.push(format!("-Dorg.lwjgl.opengl.libname={gl_library}"));
                jvm_args.push(format!("-Dorg.lwjgl.egl.libname={egl_library}"));
                jvm_args.push("-Dorg.lwjgl.vulkan.libname=libvulkan.so".to_string());
                jvm_args.push(format!("-Dorg.lwjgl.librarypath={}", natives_dir.display()));
                jvm_args.push("-Dglfwstub.initEgl=false".to_string());
                // The version JSON points JNA/LWJGL at the native directory,
                // which is read-only on Android. Use a writable game-local
                // temp directory and override the earlier values.
                let temporary = game_dir.join("tmp");
                let _ = std::fs::create_dir_all(&temporary);
                jvm_args.push(format!("-Djava.io.tmpdir={}", temporary.display()));
                jvm_args.push(format!("-Djna.tmpdir={}", temporary.display()));
                jvm_args.push(format!(
                    "-Dorg.lwjgl.system.SharedLibraryExtractPath={}",
                    temporary.display()
                ));
                jvm_args.push(format!("-Dio.netty.native.workdir={}", temporary.display()));

                env.extend(renderer_environment(
                    &android.renderer,
                    &android.native_library_dir,
                    &game_dir,
                ));
                let mut search: Vec<PathBuf> = vec![
                    natives_dir.clone(),
                    java_home.join("lib"),
                    java_home.join("lib").join("server"),
                ];
                search.dedup();
                env.insert("LD_LIBRARY_PATH".to_string(), join_classpath(&search));
                Some(normalize_renderer(&android.renderer).to_string())
            }
        };

        // The logging config is injected by the launcher, not by the version
        // json. Use the patched config for the Log4Shell window.
        let log4j_fix = needs_log4j_fix(&resolved.base_id);
        let log_config = if log4j_fix {
            let path = layout.log_configs().join(LOG4J_FIX_FILE);
            if !path.is_file() {
                write_atomic(&path, LOG4J_FIX_XML.as_bytes())?;
            }
            Some(path)
        } else {
            resolved
                .raw
                .logging
                .as_ref()
                .and_then(|logging| logging.client.as_ref())
                .map(|client| layout.log_configs().join(&client.file.id))
                .filter(|path| path.is_file())
        };
        if let Some(log_config) = &log_config
            && !has_flag(&version_jvm, "-Dlog4j.configurationFile")
        {
            jvm_args.push(format!(
                "-Dlog4j.configurationFile={}",
                log_config.display()
            ));
        }

        jvm_args.extend(default_jvm);
        jvm_args.extend(instance.jvm_args());
        jvm_args.extend(options.extra_jvm_args.iter().cloned());
        // authlib-injector must install before Minecraft's authlib loads.
        jvm_args.extend(account.jvm_args());
        jvm_args.extend(version_jvm);
        if matches!(target, PlanTarget::Desktop(_))
            && cfg!(target_os = "macos")
            && !jvm_args.iter().any(|arg| arg == "-XstartOnFirstThread")
        {
            jvm_args.push("-XstartOnFirstThread".to_string());
        }

        if !has_flag(&jvm_args, "-cp") && !has_flag(&jvm_args, "-classpath") {
            jvm_args.push("-cp".to_string());
            jvm_args.push(classpath_string);
        }

        let mut game_args: Vec<String> = match resolved.legacy_game_arguments() {
            Some(arguments) => arguments,
            None => resolved.game_arguments(&argument_context),
        }
        .into_iter()
        .map(|argument| placeholders.substitute(&argument))
        .collect();
        if game_args.is_empty() {
            return Err(Error::with_detail(
                ErrorKind::Parse,
                "error.launch.no_game_arguments",
                format!("version {}", resolved.id),
            ));
        }
        if instance.overrides.fullscreen.unwrap_or(false)
            && !game_args.iter().any(|argument| argument == "--fullscreen")
        {
            game_args.push("--fullscreen".to_string());
        }
        let main_class = resolved.main_class()?.to_string();
        // Deduplicate each segment separately so the Android host rebuilds the
        // exact same argv from `jvm_args + main_class + game_args`.
        let jvm_args = dedupe_flags(jvm_args);
        let game_args = dedupe_flags(game_args);
        let mut args = jvm_args.clone();
        args.push(main_class.clone());
        args.extend(game_args.iter().cloned());

        let cwd = game_dir;
        fs::create_dir_all(&cwd)?;
        let log_file = cwd.join("logs").join(format!(
            "fograin-{}.log",
            time::OffsetDateTime::now_utc().unix_timestamp()
        ));
        if let Some(parent) = log_file.parent() {
            fs::create_dir_all(parent)?;
        }

        let (program, jvm_library, jli_library) = match target {
            PlanTarget::Desktop(java) => (java.executable.clone(), None, None),
            PlanTarget::Android(android) => (
                None,
                Some(android.jvm_library.clone()),
                android.jli_library.clone(),
            ),
        };

        let mut plan = Self {
            platform: context.platform,
            instance_id: instance.id.clone(),
            java_home,
            jvm_library,
            jli_library,
            program,
            args,
            jvm_args,
            main_class,
            game_args,
            cwd,
            env,
            classpath,
            natives_dir,
            game_dir: instance.game_dir(layout),
            assets_dir: layout.assets(),
            asset_index: asset_index.map(|index| index.id),
            log_config,
            log_file,
            argfile: None,
            pathing_jar: None,
            features: features.0,
            renderer,
        };

        if let PlanTarget::Desktop(java) = target {
            plan.apply_command_length_limit(
                layout,
                instance,
                java,
                options.force_argfile,
                options.command_length_limit,
            )?;
        }
        Ok(plan)
    }

    /// Human-readable command line for logs and `--dry-run`.
    ///
    /// Account tokens are replaced with `***`; use [`LaunchPlan::args`] when
    /// the exact argv is required.
    #[must_use]
    pub fn display(&self) -> String {
        let mut parts = vec![match &self.program {
            Some(program) => quote_for_display(&program.display().to_string()),
            // The embedded JVM has no executable; `java` is the placeholder
            // `JLI_Launch` expects for `argv[0]`.
            None => "java".to_string(),
        }];
        parts.extend(
            redact_arguments(&self.args)
                .iter()
                .map(|arg| quote_for_display(arg)),
        );
        parts.join(" ")
    }

    /// Approximate command-line length in bytes, matching the Windows limit.
    #[must_use]
    pub fn command_length(&self) -> usize {
        self.program
            .as_ref()
            .map_or(0, |program| program.display().to_string().len())
            + self
                .args
                .iter()
                .map(|argument| argument.len() + 1)
                .sum::<usize>()
    }

    fn apply_command_length_limit(
        &mut self,
        layout: &Layout,
        instance: &Instance,
        java: &JavaRuntime,
        force: bool,
        configured_limit: Option<usize>,
    ) -> Result<()> {
        let limit = configured_limit.or(if cfg!(target_os = "windows") {
            Some(32767)
        } else {
            None
        });
        if !force && limit.is_none_or(|limit| self.command_length() <= limit) {
            return Ok(());
        }
        let limit = limit.unwrap_or(0);

        // Java 8 has no @argfile. A pathing jar keeps the classpath out of the
        // command line and works on every Java version.
        if java.major().is_none_or(|major| major < 9) {
            let jar = layout
                .instance_dir(&instance.id)
                .join("fograin-classpath.jar");
            write_pathing_jar(&jar, &self.classpath)?;
            let mut replaced = false;
            let mut args = Vec::with_capacity(self.args.len());
            let mut index = 0;
            while index < self.args.len() {
                let argument = &self.args[index];
                if argument == "-cp" || argument == "-classpath" {
                    args.push(argument.clone());
                    if index + 1 < self.args.len() {
                        args.push(jar.display().to_string());
                        index += 2;
                        replaced = true;
                        continue;
                    }
                }
                args.push(argument.clone());
                index += 1;
            }
            if !replaced {
                args.push("-cp".to_string());
                args.push(jar.display().to_string());
            }
            self.args = args;
            self.pathing_jar = Some(jar);
            if limit != 0 && self.command_length() > limit {
                // With the classpath removed this should be impossible for
                // real versions; report it rather than truncating.
                return Err(Error::with_detail(
                    ErrorKind::Unsupported,
                    "error.launch.command_too_long",
                    format!(
                        "{} bytes after pathing jar, limit {limit}",
                        self.command_length()
                    ),
                ));
            }
            return Ok(());
        }

        let argfile = layout.instance_dir(&instance.id).join("launch-args.txt");
        write_argfile(&argfile, &self.args)?;
        self.args = vec![format!("@{}", argfile.display())];
        self.argfile = Some(argfile);
        Ok(())
    }
}

fn join_classpath(paths: &[PathBuf]) -> String {
    paths
        .iter()
        .map(|path| path.display().to_string())
        .collect::<Vec<_>>()
        .join(CLASSPATH_SEPARATOR)
}

fn require_file(path: &Path, message_key: &str) -> Result<()> {
    if path.is_file() {
        Ok(())
    } else {
        Err(Error::with_detail(
            ErrorKind::NotFound,
            message_key,
            path.display().to_string(),
        ))
    }
}

fn has_flag(args: &[String], flag: &str) -> bool {
    args.iter()
        .any(|argument| argument == flag || argument.starts_with(&format!("{flag}=")))
}

/// Removes exact duplicate flags while preserving the first occurrence.
///
/// Only flags with no value are considered; `-p a -p b` must stay intact.
fn dedupe_flags(args: Vec<String>) -> Vec<String> {
    let mut seen = HashSet::new();
    let mut output = Vec::with_capacity(args.len());
    let mut index = 0;
    while index < args.len() {
        let argument = &args[index];
        let takes_value = matches!(
            argument.as_str(),
            "-cp"
                | "-classpath"
                | "--username"
                | "--version"
                | "--gameDir"
                | "--assetsDir"
                | "--assetIndex"
                | "--uuid"
                | "--accessToken"
                | "--userType"
                | "--versionType"
                | "--width"
                | "--height"
                | "--demo"
                | "--clientId"
                | "--xuid"
                | "--quickPlayPath"
                | "--quickPlaySingleplayer"
                | "--quickPlayMultiplayer"
                | "--quickPlayRealms"
                | "--add-opens"
                | "--add-exports"
                | "--add-modules"
                | "--add-reads"
                | "--patch-module"
                | "--module-path"
                | "--upgrade-module-path"
                | "--limit-modules"
                | "-p"
        );
        if !argument.starts_with('-') || takes_value {
            output.push(argument.clone());
            index += 1;
            continue;
        }
        if seen.insert(argument.clone()) {
            output.push(argument.clone());
        }
        index += 1;
    }
    output
}

fn game_assets_dir(
    layout: &Layout,
    instance: &Instance,
    index: Option<&crate::version::AssetIndexRef>,
) -> PathBuf {
    let Some(index) = index else {
        return layout.assets();
    };
    let path = layout.asset_indexes().join(format!("{}.json", index.id));
    if let Ok(bytes) = fs::read(&path)
        && let Ok(parsed) = AssetIndex::parse(&bytes)
    {
        if parsed.map_to_resources.unwrap_or(false) {
            return instance.game_dir(layout).join("resources");
        }
        if parsed.virtual_assets.unwrap_or(false) {
            return layout.virtual_assets(&index.id);
        }
    }
    layout.assets()
}

fn prepare_natives(
    layout: &Layout,
    resolved: &ResolvedVersion,
    libraries: &[ResolvedLibrary],
    arch: fg_java::JavaArch,
    natives_dir: &Path,
) -> Result<()> {
    let natives: Vec<(&ResolvedLibrary, &str, &crate::version::ExtractRule)> = libraries
        .iter()
        .filter_map(|library| match &library.kind {
            LibraryKind::Native {
                classifier,
                extract,
            } => Some((library, classifier.as_str(), extract)),
            LibraryKind::Classpath => None,
        })
        .collect();

    if natives.is_empty() {
        fs::create_dir_all(natives_dir)?;
        return Ok(());
    }

    let digest = natives_digest(&resolved.id, arch, &natives);
    let marker = natives_dir.join(".fograin-natives");
    if fs::read_to_string(&marker)
        .ok()
        .is_some_and(|value| value.trim() == digest)
    {
        return Ok(());
    }

    if natives_dir.exists() {
        fs::remove_dir_all(natives_dir)?;
    }
    fs::create_dir_all(natives_dir)?;

    for (library, _, extract) in &natives {
        let jar = layout.libraries().join(&library.artifact.path);
        require_file(&jar, "error.launch.natives_missing")?;
        extract_zip(&jar, natives_dir, &extract.exclude)?;
    }
    write_atomic(&marker, digest.as_bytes())?;
    Ok(())
}

fn natives_digest(
    version_id: &str,
    arch: fg_java::JavaArch,
    natives: &[(&ResolvedLibrary, &str, &crate::version::ExtractRule)],
) -> String {
    let mut hasher = Sha1::new();
    hasher.update(version_id.as_bytes());
    hasher.update(arch.as_rule_str().as_bytes());
    for (library, classifier, _) in natives {
        hasher.update(classifier.as_bytes());
        hasher.update(library.artifact.path.as_bytes());
    }
    hasher
        .finalize()
        .iter()
        .map(|byte| format!("{byte:02x}"))
        .collect()
}

fn extract_zip(jar: &Path, destination: &Path, exclude: &[String]) -> Result<()> {
    let file = fs::File::open(jar)?;
    let mut archive = ZipArchive::new(file).map_err(|error| {
        Error::with_detail(
            ErrorKind::Parse,
            "error.launch.natives_zip",
            format!("{}: {error}", jar.display()),
        )
    })?;
    for index in 0..archive.len() {
        let mut entry = archive.by_index(index).map_err(|error| {
            Error::with_detail(
                ErrorKind::Parse,
                "error.launch.natives_zip",
                format!("{}: {error}", jar.display()),
            )
        })?;
        if entry.is_dir() {
            continue;
        }
        let Some(name) = entry.enclosed_name() else {
            continue;
        };
        let name_string = name.to_string_lossy().replace('\\', "/");
        if exclude
            .iter()
            .any(|prefix| name_string.starts_with(prefix.trim_end_matches('*')))
        {
            continue;
        }
        let path = destination.join(&name);
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        let mut output = fs::File::create(&path)?;
        std::io::copy(&mut entry, &mut output)?;
    }
    Ok(())
}

/// Materializes `map_to_resources` / `virtual` assets if install did not.
fn prepare_legacy_assets(
    layout: &Layout,
    instance: &Instance,
    index: &crate::version::AssetIndexRef,
) -> Result<()> {
    let path = layout.asset_indexes().join(format!("{}.json", index.id));
    let bytes = match fs::read(&path) {
        Ok(bytes) => bytes,
        Err(error) if error.kind() == std::io::ErrorKind::NotFound => return Ok(()),
        Err(error) => return Err(error.into()),
    };
    let index_file = AssetIndex::parse(&bytes)?;
    let map_to_resources = index_file.map_to_resources.unwrap_or(false);
    let virtual_assets = index_file.virtual_assets.unwrap_or(false);
    if !map_to_resources && !virtual_assets {
        return Ok(());
    }

    let destination = if map_to_resources {
        instance.game_dir(layout).join("resources")
    } else {
        layout.virtual_assets(&index.id)
    };
    for (name, object) in &index_file.objects {
        let source = layout
            .asset_objects()
            .join(&object.hash[..2])
            .join(&object.hash);
        let target = destination.join(name);
        link_or_copy_sync(&source, &target)?;
    }
    Ok(())
}

fn link_or_copy_sync(source: &Path, destination: &Path) -> Result<()> {
    if destination.is_file() {
        let destination_len = fs::metadata(destination)
            .ok()
            .map(|metadata| metadata.len());
        let source_len = fs::metadata(source).ok().map(|metadata| metadata.len());
        if destination_len.is_some() && destination_len == source_len {
            return Ok(());
        }
    }
    if let Some(parent) = destination.parent() {
        fs::create_dir_all(parent)?;
    }
    match fs::hard_link(source, destination) {
        Ok(()) => Ok(()),
        Err(_) => fs::copy(source, destination)
            .map(|_| ())
            .map_err(Error::from),
    }
}

/// Substitution table for `${...}` placeholders.
#[derive(Debug, Clone, Default)]
struct Placeholders(HashMap<String, String>);

impl Placeholders {
    fn new() -> Self {
        Self::default()
    }

    fn insert(&mut self, key: impl Into<String>, value: impl Into<String>) {
        self.0.insert(key.into(), value.into());
    }

    fn substitute(&self, input: &str) -> String {
        substitute(input, &self.0)
    }
}

/// Replaces `${name}` placeholders. Unknown names become empty strings, which
/// is safer than leaking a literal `${...}` into the game command line.
#[must_use]
pub fn substitute(input: &str, values: &HashMap<String, String>) -> String {
    let mut output = String::with_capacity(input.len());
    let mut rest = input;
    while let Some(start) = rest.find("${") {
        output.push_str(&rest[..start]);
        let after = &rest[start + 2..];
        let Some(end) = after.find('}') else {
            output.push_str(&rest[start..]);
            return output;
        };
        let key = &after[..end];
        if let Some(value) = values.get(key) {
            output.push_str(value);
        }
        rest = &after[end + 1..];
    }
    output.push_str(rest);
    output
}

fn quote_for_display(value: &str) -> String {
    if value.is_empty() || value.contains([' ', '\t', '"', '\'']) {
        format!("\"{}\"", value.replace('"', "\\\""))
    } else {
        value.to_string()
    }
}

fn write_argfile(path: &Path, args: &[String]) -> Result<()> {
    let mut text = String::new();
    for argument in args {
        if argument.contains([' ', '\t', '"', '\'', '#']) {
            text.push('"');
            text.push_str(&argument.replace('\\', "\\\\").replace('"', "\\\""));
            text.push('"');
        } else {
            text.push_str(argument);
        }
        text.push('\n');
    }
    write_atomic(path, text.as_bytes())
}

/// Writes a pathing jar: a manifest-only jar whose `Class-Path` lists the real
/// jars. Used for Java 8 when the Windows command line would overflow.
fn write_pathing_jar(path: &Path, classpath: &[PathBuf]) -> Result<()> {
    let mut urls = Vec::with_capacity(classpath.len());
    for entry in classpath {
        let url = Url::from_file_path(entry).map_err(|()| {
            Error::with_detail(
                ErrorKind::InvalidInput,
                "error.launch.classpath_url",
                entry.display().to_string(),
            )
        })?;
        urls.push(url.to_string());
    }
    let manifest = manifest_with_class_path(&urls);
    let bytes = zip_with_manifest(&manifest)?;
    write_atomic(path, &bytes)
}

fn manifest_with_class_path(urls: &[String]) -> String {
    // JAR manifests wrap at 72 bytes; continuation lines start with one space.
    let mut lines = vec![
        "Manifest-Version: 1.0".to_string(),
        "Created-By: Fograin".to_string(),
    ];
    let mut current = "Class-Path:".to_string();
    for url in urls {
        let separator = " ";
        if current.len() + separator.len() + url.len() > 70 && !current.ends_with(':') {
            lines.push(current);
            current = format!(" {url}");
        } else {
            current.push_str(separator);
            current.push_str(url);
        }
    }
    lines.push(current);
    let mut manifest = lines.join("\r\n");
    manifest.push_str("\r\n\r\n");
    manifest
}

fn zip_with_manifest(manifest: &str) -> Result<Vec<u8>> {
    let mut buffer = std::io::Cursor::new(Vec::new());
    {
        let mut zip = ZipWriter::new(&mut buffer);
        let options =
            SimpleFileOptions::default().compression_method(zip::CompressionMethod::Stored);
        zip.start_file("META-INF/MANIFEST.MF", options)
            .map_err(zip_error)?;
        zip.write_all(manifest.as_bytes()).map_err(Error::from)?;
        zip.finish().map_err(zip_error)?;
    }
    Ok(buffer.into_inner())
}

fn zip_error(error: zip::result::ZipError) -> Error {
    Error::with_detail(ErrorKind::Internal, "error.launch.zip", error.to_string())
}

/// One line of game output.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum LogStream {
    Stdout,
    Stderr,
}

/// Parsed `<log4j:Event>` block (§9 item 8).
///
/// Minecraft 1.7+ writes XML events to stdout. Keeping the fields structured
/// lets the UI filter by level/logger and lets the CLI print a readable line.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Log4jEvent {
    pub logger: String,
    pub timestamp_ms: Option<i64>,
    pub level: String,
    pub thread: String,
    pub message: String,
}

impl Log4jEvent {
    /// Parses one complete `<log4j:Event>...</log4j:Event>` block.
    #[must_use]
    pub fn parse(xml: &str) -> Option<Self> {
        if !xml.contains("<log4j:Event") {
            return None;
        }
        let message = extract_element(xml, "log4j:Message")?;
        Some(Self {
            logger: attribute(xml, "logger").unwrap_or_default().to_string(),
            timestamp_ms: attribute(xml, "timestamp").and_then(|value| value.parse().ok()),
            level: attribute(xml, "level").unwrap_or_default().to_string(),
            thread: attribute(xml, "thread").unwrap_or_default().to_string(),
            message: unescape_xml(&message),
        })
    }

    /// `[13:41:48] [Render thread/INFO]: Setting user: Steve`
    #[must_use]
    pub fn format(&self) -> String {
        format!(
            "[{}] [{}/{}]: {}",
            self.timestamp_ms
                .map_or_else(|| "-".to_string(), format_timestamp),
            if self.thread.is_empty() {
                "?"
            } else {
                &self.thread
            },
            if self.level.is_empty() {
                "INFO"
            } else {
                &self.level
            },
            self.message
        )
    }
}

fn attribute<'a>(xml: &'a str, name: &str) -> Option<&'a str> {
    let needle = format!("{name}=\"");
    let start = xml.find(&needle)? + needle.len();
    let rest = &xml[start..];
    let end = rest.find('"')?;
    Some(&rest[..end])
}

fn extract_element(xml: &str, name: &str) -> Option<String> {
    let open = format!("<{name}>");
    let close = format!("</{name}>");
    let start = xml.find(&open)? + open.len();
    let rest = &xml[start..];
    let end = rest.find(&close)?;
    let value = rest[..end].trim();
    let value = value
        .strip_prefix("<![CDATA[")
        .and_then(|value| value.strip_suffix("]]>"))
        .unwrap_or(value);
    Some(value.to_string())
}

fn unescape_xml(value: &str) -> String {
    value
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

fn format_timestamp(milliseconds: i64) -> String {
    let seconds = milliseconds.div_euclid(1000);
    let Ok(datetime) = time::OffsetDateTime::from_unix_timestamp(seconds) else {
        return "?".to_string();
    };
    let offset = time::UtcOffset::current_local_offset().unwrap_or(time::UtcOffset::UTC);
    let local = datetime.to_offset(offset);
    format!(
        "{:02}:{:02}:{:02}",
        local.hour(),
        local.minute(),
        local.second()
    )
}

/// Events emitted while the game runs.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum GameEvent {
    Started {
        pid: Option<u32>,
    },
    Line {
        stream: LogStream,
        /// Formatted, human-readable line written to the log file.
        text: String,
        /// Structured event when the line came from a log4j XML block.
        log4j: Option<Log4jEvent>,
    },
    /// First line that implies the game window/loop is up.
    WindowReady,
    Exited {
        code: Option<i32>,
        success: bool,
    },
}

/// Result of a finished game process.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct GameExit {
    pub code: Option<i32>,
    pub success: bool,
    pub duration: Duration,
    pub log_file: PathBuf,
    pub window_ready: bool,
}

/// How long the exit may take to observe once the game is gone or a stop is
/// requested, shared by the exit status and the log drain.
///
/// The readers only see end-of-file once every process holding the inherited
/// pipes exits, and a game may have handed its stdout/stderr to helpers that
/// outlive it, so an unbounded drain would keep `stop` — and `wait` — pending
/// for as long as those helpers live.
const EXIT_LIMIT: Duration = Duration::from_secs(2);

/// Running game process with log streaming.
pub struct GameProcess {
    child: Child,
    pid: Option<u32>,
    events: broadcast::Sender<GameEvent>,
    stdout_task: JoinHandle<()>,
    stderr_task: JoinHandle<()>,
    started: Instant,
    log_file: PathBuf,
    window_ready: Arc<AtomicBool>,
}

impl GameProcess {
    /// Spawns the command from `plan`.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Io`] when the process cannot be started or the log
    /// file cannot be created.
    pub fn spawn(plan: &LaunchPlan) -> Result<Self> {
        // Android plans are executed by the embedded runtime, never spawned.
        let program = plan.program.as_ref().ok_or_else(|| {
            Error::new(ErrorKind::Unsupported, "error.launch.android_requires_plan")
        })?;
        let log_dir = plan.game_dir.join("logs");
        fs::create_dir_all(&log_dir)?;
        let log_file = plan.log_file.clone();
        let file = fs::OpenOptions::new()
            .create(true)
            .append(true)
            .open(&log_file)?;
        let file = Arc::new(Mutex::new(file));

        let mut command = tokio::process::Command::new(program);
        command
            .args(&plan.args)
            .current_dir(&plan.cwd)
            .envs(&plan.env)
            .stdin(Stdio::null())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        #[cfg(target_os = "windows")]
        {
            // CREATE_NO_WINDOW; the method is inherent on tokio's Command.
            command.creation_flags(fg_core::CREATE_NO_WINDOW);
        }

        let mut child = command.spawn().map_err(|error| {
            Error::with_detail(
                ErrorKind::Io,
                "error.launch.spawn",
                format!("{}: {error}", program.display()),
            )
        })?;
        let pid = child.id();
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();

        let (events, _) = broadcast::channel(1024);
        let window_ready = Arc::new(AtomicBool::new(false));
        let started = Instant::now();
        let stdout_task = tokio::spawn(read_stream(
            stdout,
            LogStream::Stdout,
            events.clone(),
            file.clone(),
            window_ready.clone(),
        ));
        let stderr_task = tokio::spawn(read_stream(
            stderr,
            LogStream::Stderr,
            events.clone(),
            file,
            window_ready.clone(),
        ));
        let _ = events.send(GameEvent::Started { pid });

        Ok(Self {
            child,
            pid,
            events,
            stdout_task,
            stderr_task,
            started,
            log_file,
            window_ready,
        })
    }

    /// Process id, when the OS reported one.
    #[must_use]
    pub fn pid(&self) -> Option<u32> {
        self.pid
    }

    /// File receiving the merged stdout/stderr stream.
    #[must_use]
    pub fn log_file(&self) -> &Path {
        &self.log_file
    }

    /// Subscribes to log lines and lifecycle events.
    #[must_use]
    pub fn subscribe(&self) -> broadcast::Receiver<GameEvent> {
        self.events.subscribe()
    }

    /// Waits for the game to exit and flushes the log readers.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Io`] when waiting fails.
    pub async fn wait(self) -> Result<GameExit> {
        self.wait_with_kill(std::future::pending()).await
    }

    /// Waits for the game to exit, terminating it when `kill` resolves.
    ///
    /// The log readers keep running until the child exits, so callers can
    /// forward their events while this future owns the process handle. This is
    /// the only place that emits [`GameEvent::Exited`]; polling only the log
    /// stream would miss a clean exit or a requested stop.
    ///
    /// One deadline covers the whole exit: a stop request bounds the exit
    /// status and the log drain together, and a clean exit bounds the drain
    /// alone. A game that spawned helpers therefore cannot keep `stop` pending
    /// by holding the inherited log pipes.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Io`] when waiting fails.
    pub async fn wait_with_kill(
        mut self,
        kill: impl std::future::Future<Output = ()>,
    ) -> Result<GameExit> {
        tokio::pin!(kill);
        let exited = tokio::select! {
            status = self.child.wait() => Some(status.map_err(|error| {
                Error::with_detail(ErrorKind::Io, "error.launch.wait", error.to_string())
            })?),
            () = &mut kill => None,
        };
        let deadline = tokio::time::Instant::now() + EXIT_LIMIT;
        let status = match exited {
            Some(status) => Some(status),
            None => {
                let _ = self.child.start_kill();
                match tokio::time::timeout_at(deadline, self.child.wait()).await {
                    Ok(status) => Some(status.map_err(|error| {
                        Error::with_detail(ErrorKind::Io, "error.launch.wait", error.to_string())
                    })?),
                    Err(_) => {
                        warn!(pid = ?self.pid, "game process did not report its exit");
                        None
                    }
                }
            }
        };
        drain_logs(self.stdout_task, self.stderr_task, deadline).await;
        let code = status.and_then(|status| status.code());
        let success = status.is_some_and(|status| status.success());
        let _ = self.events.send(GameEvent::Exited { code, success });
        Ok(GameExit {
            code,
            success,
            duration: self.started.elapsed(),
            log_file: self.log_file,
            window_ready: self.window_ready.load(Ordering::Relaxed),
        })
    }

    /// Requests termination.
    ///
    /// # Errors
    ///
    /// Returns [`ErrorKind::Io`] when the OS rejects the request.
    pub fn kill(&mut self) -> Result<()> {
        self.child.start_kill().map_err(|error| {
            Error::with_detail(ErrorKind::Io, "error.launch.kill", error.to_string())
        })
    }
}

/// Flushes what the log readers still buffer, then drops them.
///
/// `read_stream` ends at end-of-file, which the kernel reports only after the
/// last writer closes the pipe, so waiting without a deadline would stall
/// every caller of [`GameProcess::wait_with_kill`]. Whatever arrived before
/// `deadline` is already flushed to the log file line by line.
async fn drain_logs(
    mut stdout: JoinHandle<()>,
    mut stderr: JoinHandle<()>,
    deadline: tokio::time::Instant,
) {
    let drain = async {
        let _ = std::pin::Pin::new(&mut stdout).await;
        let _ = std::pin::Pin::new(&mut stderr).await;
    };
    if tokio::time::timeout_at(deadline, drain).await.is_err() {
        stdout.abort();
        stderr.abort();
        warn!("dropped the log readers while a process still held the pipes");
    }
}

async fn read_stream(
    stream: Option<impl tokio::io::AsyncRead + Unpin>,
    which: LogStream,
    events: broadcast::Sender<GameEvent>,
    file: Arc<Mutex<fs::File>>,
    window_ready: Arc<AtomicBool>,
) {
    let Some(stream) = stream else {
        return;
    };
    let mut reader = BufReader::new(stream);
    let mut buffer = Vec::new();
    let mut pending = String::new();

    loop {
        buffer.clear();
        match reader.read_until(b'\n', &mut buffer).await {
            Ok(0) | Err(_) => break,
            Ok(_) => {}
        }
        while matches!(buffer.last(), Some(b'\n' | b'\r')) {
            buffer.pop();
        }
        let line = String::from_utf8_lossy(&buffer).to_string();

        if !pending.is_empty() {
            pending.push('\n');
            pending.push_str(&line);
            if pending.contains("</log4j:Event>") {
                emit_log4j(&pending, which, &events, &file, &window_ready);
                pending.clear();
            }
            continue;
        }

        if let Some(start) = line.find("<log4j:Event") {
            let prefix = line[..start].trim();
            if !prefix.is_empty() {
                emit_line(prefix, which, &events, &file, &window_ready, None);
            }
            pending = line[start..].to_string();
            if pending.contains("</log4j:Event>") {
                emit_log4j(&pending, which, &events, &file, &window_ready);
                pending.clear();
            }
            continue;
        }

        emit_line(&line, which, &events, &file, &window_ready, None);
    }

    if !pending.trim().is_empty() {
        emit_line(&pending, which, &events, &file, &window_ready, None);
    }
}

fn emit_log4j(
    xml: &str,
    which: LogStream,
    events: &broadcast::Sender<GameEvent>,
    file: &Arc<Mutex<fs::File>>,
    window_ready: &Arc<AtomicBool>,
) {
    match Log4jEvent::parse(xml) {
        Some(event) => {
            let text = event.format();
            emit_line(&text, which, events, file, window_ready, Some(event));
        }
        None => emit_line(xml, which, events, file, window_ready, None),
    }
}

fn emit_line(
    text: &str,
    which: LogStream,
    events: &broadcast::Sender<GameEvent>,
    file: &Arc<Mutex<fs::File>>,
    window_ready: &Arc<AtomicBool>,
    log4j: Option<Log4jEvent>,
) {
    if let Ok(mut file) = file.lock() {
        let _ = writeln!(file, "{text}");
        let _ = file.flush();
    }
    let _ = events.send(GameEvent::Line {
        stream: which,
        text: text.to_string(),
        log4j,
    });
    if is_window_ready_line(text) && !window_ready.swap(true, Ordering::Relaxed) {
        let _ = events.send(GameEvent::WindowReady);
    }
}

/// Heuristic used by §9 step 9 to hide the launcher after the game window is up.
#[must_use]
pub fn is_window_ready_line(line: &str) -> bool {
    line.contains("Setting user:")
        || line.contains("LWJGL Version")
        || line.contains("Backend library: LWJGL")
}

/// Whether this Minecraft version predates the arm64-capable LWJGL layout.
///
/// 1.18.2 and older use `natives`/`natives-osx` jars that contain only x86_64
/// dylibs; 1.19 moved to separate `natives-macos-arm64` libraries.
#[must_use]
pub fn needs_x86_64_java(version_id: &str) -> bool {
    let Some(rest) = version_id.strip_prefix("1.") else {
        return false;
    };
    let mut parts = rest.split('.').filter_map(|part| part.parse::<u32>().ok());
    let Some(minor) = parts.next() else {
        return false;
    };
    minor < 19
}

/// Client jar for a resolved profile.
///
/// Loader profiles (`inheritsFrom`) do not ship a jar of their own; the vanilla
/// jar lives under the base version id.
#[must_use]
pub fn client_jar_path(layout: &Layout, resolved: &ResolvedVersion) -> PathBuf {
    let child = layout.version_jar(&resolved.id);
    if resolved.id != resolved.base_id && !child.is_file() {
        layout.version_jar(&resolved.base_id)
    } else {
        child
    }
}

/// Checks that all installed files for a launch exist.
///
/// # Errors
///
/// Returns [`ErrorKind::NotFound`] with a list of missing files.
pub fn verify_installed(
    layout: &Layout,
    resolved: &ResolvedVersion,
    context: &RuleContext,
) -> Result<()> {
    require_file(
        &client_jar_path(layout, resolved),
        "error.launch.client_missing",
    )?;
    let libraries = resolved.libraries(context)?;
    let mut missing: Vec<String> = crate::install::InstallMeta::load(layout, &resolved.id)
        .map(|meta| meta.loader_outputs)
        .unwrap_or_default()
        .into_iter()
        .map(|output| layout.root().join(output.path))
        .filter(|path| !path.is_file())
        .map(|path| path.display().to_string())
        .collect();
    missing.extend(
        libraries
            .iter()
            .map(|library| layout.libraries().join(&library.artifact.path))
            .filter(|path| !path.is_file())
            .map(|path| path.display().to_string()),
    );
    missing.truncate(5);
    if !missing.is_empty() {
        return Err(Error::with_detail(
            ErrorKind::NotFound,
            "error.launch.incomplete",
            missing.join(", "),
        ));
    }
    Ok(())
}

/// Removes a stale argfile/pathing jar after a successful start.
pub fn cleanup_launch_artifacts(plan: &LaunchPlan) {
    for path in [plan.argfile.as_ref(), plan.pathing_jar.as_ref()]
        .into_iter()
        .flatten()
    {
        if let Err(error) = fs::remove_file(path)
            && error.kind() != std::io::ErrorKind::NotFound
        {
            warn!(path = %path.display(), %error, "cannot remove launch artifact");
        }
    }
}

#[cfg(test)]
mod tests {
    use std::collections::HashMap;

    use fg_auth::{Account, AccountKind, AuthlibInjector, OfflineAccount};

    fn offline_session() -> AuthSession {
        AuthSession::offline(&OfflineAccount::new("Steve").expect("account"))
    }

    use fg_core::DownloadSource;
    use fg_java::{JavaArch, JavaSource, JavaVersion};
    use fg_net::{Downloader, MirrorTable, Region};

    use super::*;
    use crate::layout::Layout;
    use crate::rules::OsInfo;

    fn layout() -> (tempfile::TempDir, Layout) {
        let directory = tempfile::tempdir().expect("tempdir");
        let layout = Layout::new(directory.path());
        layout.ensure_base_dirs().expect("dirs");
        (directory, layout)
    }

    fn fake_java_arch(arch: JavaArch) -> JavaRuntime {
        JavaRuntime {
            kind: fg_java::JavaRuntimeKind::Desktop,
            home: PathBuf::from("/jdk-21"),
            executable: Some(PathBuf::from("/jdk-21/bin/java")),
            version: Some(JavaVersion {
                major: 21,
                full: "21.0.9".into(),
            }),
            arch,
            vendor: None,
            source: JavaSource::ExtraRoot,
            jvm_library: None,
            jli_library: None,
        }
    }

    fn context() -> RuleContext {
        RuleContext::new(
            OsInfo {
                name: "osx".into(),
                arch: JavaArch::Arm64,
                version: Some("15.1".into()),
            },
            Features::new(),
        )
    }

    fn install_fixture_version(layout: &Layout, instance: &Instance, id: &str, fixture: &str) {
        let version = crate::version::VersionJson::parse(fixture.as_bytes()).expect("parse");
        std::fs::create_dir_all(layout.version_dir(id)).expect("version dir");
        std::fs::write(
            layout.version_json(id),
            serde_json::to_vec(&version).expect("serialize"),
        )
        .expect("write json");
        std::fs::write(layout.version_jar(id), b"jar").expect("jar");

        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local(id)
        .expect("resolve");
        let libraries = resolved.libraries(&context()).expect("libraries");
        for library in libraries {
            let path = layout.libraries().join(&library.artifact.path);
            std::fs::create_dir_all(path.parent().expect("parent")).expect("lib dir");
            if matches!(library.kind, LibraryKind::Native { .. }) {
                write_native_jar(&path);
            } else {
                std::fs::write(&path, b"jar").expect("lib");
            }
        }

        let index_id = version
            .asset_index
            .as_ref()
            .map(|index| index.id.clone())
            .expect("index");
        let index_json = r#"{"objects":{"a":{"hash":"aa00000000000000000000000000000000000000","size":3}},"map_to_resources":true}"#;
        let index_path = layout.asset_indexes().join(format!("{index_id}.json"));
        std::fs::write(&index_path, index_json).expect("index");
        let object = "aa00000000000000000000000000000000000000";
        let path = layout.asset_objects().join(&object[..2]).join(object);
        std::fs::create_dir_all(path.parent().expect("parent")).expect("obj dir");
        std::fs::write(path, b"abc").expect("obj");
        instance.create_layout(layout).expect("instance dirs");
    }

    fn write_native_jar(path: &Path) {
        let file = fs::File::create(path).expect("native jar");
        let mut zip = ZipWriter::new(file);
        let options = SimpleFileOptions::default();
        zip.start_file("libfoo.dylib", options).expect("entry");
        zip.write_all(b"dylib").expect("write");
        zip.start_file("META-INF/MANIFEST.MF", options)
            .expect("entry");
        zip.write_all(b"manifest").expect("write");
        zip.start_file("nested/readme.txt", options).expect("entry");
        zip.write_all(b"readme").expect("write");
        zip.finish().expect("finish");
    }

    fn build_plan(layout: &Layout, instance: &Instance) -> LaunchPlan {
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.7.10")
        .expect("resolve");
        let account = offline_session();
        LaunchPlan::build(
            layout,
            instance,
            &resolved,
            &fake_java_arch(JavaArch::X86_64),
            &account,
            &LaunchOptions {
                rule_context: Some(context()),
                ..LaunchOptions::default()
            },
        )
        .expect("build")
    }

    #[test]
    fn yggdrasil_sessions_add_the_injector_and_server_contract() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "ygg", "1.7.10").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.7.10",
            include_str!("../tests/fixtures/versions/1.7.10.json"),
        );
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.7.10")
        .expect("resolve");

        let mut account = Account::offline("Steve").expect("account");
        account.kind = AccountKind::Yggdrasil;
        account.server = Some("https://littleskin.cn/api/yggdrasil".to_string());
        account.properties = r#"{"textures":[{"name":"textures","value":"abc"}]}"#.to_string();
        account.set_tokens("access-token-1", "client-token-1");
        let session = AuthSession::yggdrasil(
            &account,
            AuthlibInjector::new(
                "/cache/authlib-injector-1.2.8.jar",
                "https://littleskin.cn/api/yggdrasil",
            ),
        )
        .expect("session");

        let plan = LaunchPlan::build(
            &layout,
            &instance,
            &resolved,
            &fake_java_arch(JavaArch::X86_64),
            &session,
            &LaunchOptions {
                rule_context: Some(context()),
                ..LaunchOptions::default()
            },
        )
        .expect("plan");
        let joined = plan.args.join(" ");
        assert!(joined.contains("--username Steve"));
        assert!(joined.contains("--accessToken access-token-1"));
        assert!(joined.contains("--userType mojang"));
        assert!(joined.contains("--userProperties {\"textures\""));
        assert!(joined.contains(
            "-javaagent:/cache/authlib-injector-1.2.8.jar=https://littleskin.cn/api/yggdrasil"
        ));
        assert!(joined.contains("-Dauthlibinjector.side=client"));
    }

    #[test]
    fn substitutes_placeholders_and_drops_unknown_ones() {
        let values = HashMap::from([
            ("auth_player_name".to_string(), "Steve".to_string()),
            ("auth_uuid".to_string(), "abc".to_string()),
        ]);
        assert_eq!(
            substitute(
                "--username ${auth_player_name} --uuid ${auth_uuid}",
                &values
            ),
            "--username Steve --uuid abc"
        );
        assert_eq!(substitute("${unknown}", &values), "");
        assert_eq!(substitute("no placeholders", &values), "no placeholders");
        assert_eq!(substitute("${unterminated", &values), "${unterminated");
    }

    #[test]
    fn dedupe_keeps_repeated_module_options_with_their_values() {
        let args = vec![
            "--add-opens".to_string(),
            "java.base/java.util.jar=mod".to_string(),
            "--add-opens".to_string(),
            "java.base/java.lang.invoke=mod".to_string(),
            "--add-exports".to_string(),
            "java.base/sun.security.util=mod".to_string(),
            "--add-exports".to_string(),
            "jdk.naming.dns/com.sun.jndi.dns=java.naming".to_string(),
            "-p".to_string(),
            "modules".to_string(),
        ];
        assert_eq!(dedupe_flags(args.clone()), args);
    }

    #[test]
    fn builds_legacy_command_with_classpath_and_natives() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.7.10", "1.7.10").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.7.10",
            include_str!("../tests/fixtures/versions/1.7.10.json"),
        );
        let plan = build_plan(&layout, &instance);

        let joined = plan.args.join(" ");
        assert!(joined.contains("net.minecraft.client.main.Main"));
        assert!(joined.contains("--version 1.7.10"));
        assert!(joined.contains("--username Steve"));
        assert!(joined.contains("--uuid 5627dd98e6be3c21b8a8e92344183641"));
        assert!(joined.contains("--accessToken 0"));
        assert!(joined.contains("-Djava.library.path="));
        assert!(joined.contains("-cp "));
        assert!(
            plan.classpath
                .iter()
                .any(|path| path.ends_with("1.7.10.jar"))
        );
        assert!(
            plan.classpath
                .iter()
                .any(|path| path.to_string_lossy().contains("lwjgl"))
        );
        assert!(plan.classpath.iter().all(|path| path.is_file()));

        let natives_dir = plan.natives_dir.clone();
        assert!(natives_dir.join("libfoo.dylib").is_file());
        assert!(!natives_dir.join("META-INF/MANIFEST.MF").exists());
        assert!(natives_dir.join("nested/readme.txt").is_file());
    }

    #[test]
    fn modern_arguments_and_conditional_resolution() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.16.5", "1.16.5").expect("instance");
        let mut instance = instance;
        instance.overrides.resolution = Some([1920, 1080]);
        install_fixture_version(
            &layout,
            &instance,
            "1.16.5",
            include_str!("../tests/fixtures/versions/1.16.5.json"),
        );
        let plan = build_plan_for(&layout, &instance, "1.16.5");
        let joined = plan.args.join(" ");
        assert!(joined.contains("--width 1920"));
        assert!(joined.contains("--height 1080"));
        assert!(
            joined.contains("-XstartOnFirstThread"),
            "{}",
            plan.display()
        );
        assert!(!joined.contains("--demo"));
    }

    fn build_plan_for(layout: &Layout, instance: &Instance, id: &str) -> LaunchPlan {
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local(id)
        .expect("resolve");
        let account = offline_session();
        LaunchPlan::build(
            layout,
            instance,
            &resolved,
            &fake_java_arch(JavaArch::X86_64),
            &account,
            &LaunchOptions {
                rule_context: Some(context()),
                ..LaunchOptions::default()
            },
        )
        .expect("build")
    }

    #[test]
    fn loader_profiles_use_the_base_client_jar() {
        let (_directory, layout) = layout();
        std::fs::create_dir_all(layout.version_dir("1.21.4")).expect("base dir");
        std::fs::write(
            layout.version_json("1.21.4"),
            include_str!("../tests/fixtures/versions/1.21.4.json"),
        )
        .expect("base json");
        std::fs::write(layout.version_jar("1.21.4"), b"jar").expect("base jar");
        std::fs::create_dir_all(layout.version_dir("fabric-loader")).expect("child dir");
        std::fs::write(
            layout.version_json("fabric-loader"),
            r#"{"id":"fabric-loader","inheritsFrom":"1.21.4","mainClass":"child.Main"}"#,
        )
        .expect("child json");

        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("fabric-loader")
        .expect("resolve");
        assert_eq!(resolved.base_id, "1.21.4");
        assert_eq!(
            client_jar_path(&layout, &resolved),
            layout.version_jar("1.21.4")
        );
    }

    #[test]
    fn builds_a_launch_plan_for_every_acceptance_fixture() {
        let fixtures: [(&str, &str); 8] = [
            ("1.0", include_str!("../tests/fixtures/versions/1.0.json")),
            (
                "1.7.10",
                include_str!("../tests/fixtures/versions/1.7.10.json"),
            ),
            (
                "1.8.9",
                include_str!("../tests/fixtures/versions/1.8.9.json"),
            ),
            (
                "1.12.2",
                include_str!("../tests/fixtures/versions/1.12.2.json"),
            ),
            (
                "1.16.5",
                include_str!("../tests/fixtures/versions/1.16.5.json"),
            ),
            (
                "1.20.1",
                include_str!("../tests/fixtures/versions/1.20.1.json"),
            ),
            (
                "1.21.4",
                include_str!("../tests/fixtures/versions/1.21.4.json"),
            ),
            (
                "26.4-snapshot-7",
                include_str!("../tests/fixtures/versions/26.4-snapshot-7.json"),
            ),
        ];
        for (id, fixture) in fixtures {
            let (_directory, layout) = layout();
            let instance = Instance::create(&layout, id, id).expect("instance");
            install_fixture_version(&layout, &instance, id, fixture);
            let plan = build_plan_for(&layout, &instance, id);
            let joined = plan.args.join(" ");
            assert!(
                joined.contains("Steve") || joined.contains("5627dd98"),
                "{id}"
            );
            assert!(
                joined.contains("--accessToken 0") || joined.contains("token:0:"),
                "{id}"
            );
            assert!(!plan.main_class.is_empty(), "{id}");
            assert!(
                plan.classpath
                    .iter()
                    .any(|path| path.ends_with(format!("{id}.jar"))),
                "{id}"
            );
        }
    }

    #[test]
    fn argfile_fallback_replaces_the_command_line() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.7.10", "1.7.10").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.7.10",
            include_str!("../tests/fixtures/versions/1.7.10.json"),
        );
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.7.10")
        .expect("resolve");
        let plan = LaunchPlan::build(
            &layout,
            &instance,
            &resolved,
            &fake_java_arch(JavaArch::X86_64),
            &offline_session(),
            &LaunchOptions {
                rule_context: Some(context()),
                force_argfile: true,
                ..LaunchOptions::default()
            },
        )
        .expect("build");
        assert_eq!(plan.args.len(), 1);
        assert!(plan.args[0].starts_with('@'));
        let argfile = plan.argfile.expect("argfile");
        assert!(argfile.is_file());
        let contents = std::fs::read_to_string(argfile).expect("read");
        assert!(contents.contains("net.minecraft.client.main.Main"));
    }

    #[test]
    fn pathing_jar_is_used_for_java_8_when_forced() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.7.10", "1.7.10").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.7.10",
            include_str!("../tests/fixtures/versions/1.7.10.json"),
        );
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.7.10")
        .expect("resolve");
        let mut java = fake_java_arch(JavaArch::X86_64);
        java.version = Some(JavaVersion {
            major: 8,
            full: "1.8.0_402".into(),
        });
        let plan = LaunchPlan::build(
            &layout,
            &instance,
            &resolved,
            &java,
            &offline_session(),
            &LaunchOptions {
                rule_context: Some(context()),
                force_argfile: true,
                ..LaunchOptions::default()
            },
        )
        .expect("build");
        let jar = plan.pathing_jar.expect("pathing jar");
        assert!(jar.is_file());
        let entries = zip_entries(&jar);
        assert_eq!(entries, ["META-INF/MANIFEST.MF"]);
        assert!(
            plan.args
                .iter()
                .any(|arg| arg == &jar.display().to_string())
        );
    }

    fn zip_entries(path: &Path) -> Vec<String> {
        let file = fs::File::open(path).expect("open");
        let mut archive = ZipArchive::new(file).expect("zip");
        (0..archive.len())
            .map(|index| {
                archive
                    .by_index(index)
                    .expect("entry")
                    .name()
                    .expect("entry name")
                    .to_string()
            })
            .collect()
    }

    #[test]
    fn parses_log4j_xml_events() {
        let xml = r#"<log4j:Event logger="flk" timestamp="1793857308348" level="INFO" thread="Render thread">
    <log4j:Message><![CDATA[Setting user: Steve]]></log4j:Message>
  </log4j:Event>"#;
        let event = Log4jEvent::parse(xml).expect("event");
        assert_eq!(event.logger, "flk");
        assert_eq!(event.level, "INFO");
        assert_eq!(event.thread, "Render thread");
        assert_eq!(event.message, "Setting user: Steve");
        let formatted = event.format();
        assert!(formatted.contains("[Render thread/INFO]: Setting user: Steve"));
        assert!(formatted.starts_with('['));
        assert!(Log4jEvent::parse("plain line").is_none());
    }

    #[test]
    fn log4j_xml_entities_are_unescaped() {
        let event = Log4jEvent::parse(
            r#"<log4j:Event logger="x" timestamp="0" level="WARN" thread="main"><log4j:Message>a &amp; b &lt;c&gt;</log4j:Message></log4j:Event>"#,
        )
        .expect("event");
        assert_eq!(event.message, "a & b <c>");
    }

    #[test]
    fn refuses_arm64_java_for_pre_1_19_natives() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.8.9", "1.8.9").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.8.9",
            include_str!("../tests/fixtures/versions/1.8.9.json"),
        );
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.8.9")
        .expect("resolve");
        let error = LaunchPlan::build(
            &layout,
            &instance,
            &resolved,
            &fake_java_arch(JavaArch::Arm64),
            &offline_session(),
            &LaunchOptions {
                rule_context: Some(context()),
                ..LaunchOptions::default()
            },
        )
        .expect_err("arm64 cannot load x86_64 LWJGL");
        assert_eq!(error.kind, ErrorKind::Unsupported);
        assert_eq!(error.message_key, "error.launch.arm64_natives");
    }

    #[test]
    fn window_marker_detection_matches_known_lines() {
        assert!(is_window_ready_line(
            "[Render thread/INFO]: Setting user: Steve"
        ));
        assert!(is_window_ready_line("[main/INFO]: LWJGL Version: 3.3.3"));
        assert!(!is_window_ready_line("Stopping!"));
    }

    #[cfg(unix)]
    #[tokio::test]
    async fn wait_with_kill_terminates_a_running_process() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "kill", "1.21.4").expect("instance");
        let plan = LaunchPlan {
            platform: LaunchPlatform::Desktop,
            instance_id: "kill".to_string(),
            java_home: PathBuf::from("/jdk-21"),
            jvm_library: None,
            jli_library: None,
            program: Some(PathBuf::from("/bin/sh")),
            args: vec!["-c".to_string(), "sleep 30".to_string()],
            jvm_args: Vec::new(),
            main_class: String::new(),
            game_args: Vec::new(),
            cwd: instance.game_dir(&layout),
            env: BTreeMap::new(),
            classpath: Vec::new(),
            natives_dir: layout.natives("kill"),
            game_dir: instance.game_dir(&layout),
            assets_dir: layout.assets(),
            asset_index: None,
            log_config: None,
            log_file: instance.game_dir(&layout).join("logs/fograin-test.log"),
            argfile: None,
            pathing_jar: None,
            features: BTreeMap::new(),
            renderer: None,
        };
        let process = GameProcess::spawn(&plan).expect("spawn");
        let started = Instant::now();
        let exit = tokio::time::timeout(
            Duration::from_secs(10),
            process.wait_with_kill(async {
                tokio::time::sleep(Duration::from_millis(150)).await;
            }),
        )
        .await
        .expect("stop should not hang")
        .expect("wait");
        assert!(started.elapsed() < Duration::from_secs(5));
        assert!(!exit.success);
    }

    /// Plan that runs `script` through `/bin/sh` for an instance named `id`.
    #[cfg(unix)]
    fn shell_plan(layout: &Layout, id: &str, script: &str) -> LaunchPlan {
        let instance = Instance::create(layout, id, "1.21.4").expect("instance");
        LaunchPlan {
            platform: LaunchPlatform::Desktop,
            instance_id: id.to_string(),
            java_home: PathBuf::from("/jdk-21"),
            jvm_library: None,
            jli_library: None,
            program: Some(PathBuf::from("/bin/sh")),
            args: vec!["-c".to_string(), script.to_string()],
            jvm_args: Vec::new(),
            main_class: String::new(),
            game_args: Vec::new(),
            cwd: instance.game_dir(layout),
            env: BTreeMap::new(),
            classpath: Vec::new(),
            natives_dir: layout.natives(id),
            game_dir: instance.game_dir(layout),
            assets_dir: layout.assets(),
            asset_index: None,
            log_config: None,
            log_file: instance.game_dir(layout).join("logs/fograin-test.log"),
            argfile: None,
            pathing_jar: None,
            features: BTreeMap::new(),
            renderer: None,
        }
    }

    /// A game may hand its stdout/stderr to helper processes. Those helpers
    /// inherit the pipes and can outlive the game, so the readers only see EOF
    /// long after the game is gone; the stop path must not wait for them.
    #[cfg(unix)]
    #[tokio::test]
    async fn stop_ignores_log_pipes_held_by_a_spawned_helper() {
        let (_directory, layout) = layout();
        let plan = shell_plan(&layout, "helpers", "sleep 10 & sleep 10");
        let process = GameProcess::spawn(&plan).expect("spawn");
        let started = Instant::now();
        let exit = tokio::time::timeout(
            Duration::from_secs(10),
            process.wait_with_kill(async {
                tokio::time::sleep(Duration::from_millis(150)).await;
            }),
        )
        .await
        .expect("a helper holding the log pipes must not wedge stop")
        .expect("wait");
        assert!(started.elapsed() < Duration::from_secs(5));
        assert!(!exit.success);
    }

    /// The same pipe lifetime applies to a clean exit: the session watcher has
    /// to report the code even when a helper keeps the log pipes open.
    #[cfg(unix)]
    #[tokio::test]
    async fn wait_reports_a_clean_exit_while_a_helper_holds_the_log_pipes() {
        let (_directory, layout) = layout();
        let plan = shell_plan(&layout, "exit", "sleep 10 &");
        let process = GameProcess::spawn(&plan).expect("spawn");
        let started = Instant::now();
        let exit = tokio::time::timeout(Duration::from_secs(10), process.wait())
            .await
            .expect("a helper holding the log pipes must not wedge wait")
            .expect("wait");
        assert!(started.elapsed() < Duration::from_secs(5));
        assert_eq!(exit.code, Some(0));
        assert!(exit.success);
    }

    #[cfg(unix)]
    #[tokio::test]
    async fn process_streams_lines_into_a_log_file() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "proc", "1.21.4").expect("instance");
        let plan = LaunchPlan {
            platform: LaunchPlatform::Desktop,
            instance_id: "proc".to_string(),
            java_home: PathBuf::from("/jdk-21"),
            jvm_library: None,
            jli_library: None,
            program: Some(PathBuf::from("/bin/sh")),
            args: vec![
                "-c".to_string(),
                "echo 'Setting user: Steve'; echo 'oops' >&2".to_string(),
            ],
            jvm_args: Vec::new(),
            main_class: String::new(),
            game_args: Vec::new(),
            cwd: instance.game_dir(&layout),
            env: BTreeMap::new(),
            classpath: Vec::new(),
            natives_dir: layout.natives("proc"),
            game_dir: instance.game_dir(&layout),
            assets_dir: layout.assets(),
            asset_index: None,
            log_config: None,
            log_file: instance.game_dir(&layout).join("logs/fograin-test.log"),
            argfile: None,
            pathing_jar: None,
            features: BTreeMap::new(),
            renderer: None,
        };
        let process = GameProcess::spawn(&plan).expect("spawn");
        let mut events = process.subscribe();
        let mut seen_window = false;
        let exit = process.wait().await.expect("wait");
        while let Ok(event) = events.try_recv() {
            if event == GameEvent::WindowReady {
                seen_window = true;
            }
        }
        assert!(exit.success);
        assert!(seen_window);
        let log = std::fs::read_to_string(&exit.log_file).expect("log");
        assert!(log.contains("Setting user: Steve"));
        assert!(log.contains("oops"));
        assert!(exit.duration > Duration::ZERO);
    }
    fn android_options(root: &Path) -> AndroidLaunchOptions {
        let java_home = root.join("android-jre");
        let libr = java_home.join("lib");
        let server = libr.join("server");
        std::fs::create_dir_all(&server).expect("jre dirs");
        std::fs::write(libr.join("libjli.so"), b"jli").expect("jli");
        std::fs::write(server.join("libjvm.so"), b"jvm").expect("jvm");
        let native = root.join("android-native");
        std::fs::create_dir_all(&native).expect("native dir");
        let runtime_jar = root.join("lwjgl-android.jar");
        std::fs::write(&runtime_jar, b"jar").expect("runtime jar");
        AndroidLaunchOptions {
            arch: JavaArch::Arm64,
            api_level: 34,
            // A stale id must still produce a GL4ES plan.
            renderer: "krypton".to_string(),
            extra_classpath: vec![runtime_jar],
            native_library_dir: native,
            java_home,
            jvm_library: server.join("libjvm.so"),
            jli_library: Some(libr.join("libjli.so")),
            log_file: root.join("logs/latest.log"),
        }
    }

    fn build_android_plan(layout: &Layout, instance: &Instance, id: &str) -> LaunchPlan {
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local(id)
        .expect("resolve");
        let account = offline_session();
        let android = android_options(layout.root());
        LaunchPlan::build_android(
            layout,
            instance,
            &resolved,
            &account,
            &LaunchOptions::default(),
            &android,
        )
        .expect("android plan")
    }

    #[test]
    fn android_plan_embeds_the_jvm_and_android_libraries() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.20.1", "1.20.1").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.20.1",
            include_str!("../tests/fixtures/versions/1.20.1.json"),
        );
        let plan = build_android_plan(&layout, &instance, "1.20.1");

        assert_eq!(plan.platform, LaunchPlatform::Android);
        assert!(plan.program.is_none());
        assert!(plan.jvm_library.as_ref().is_some_and(|path| path.is_file()));
        assert!(plan.jli_library.is_some());
        assert_eq!(plan.renderer.as_deref(), Some("gl4es"));
        assert_eq!(
            plan.env.get("POJAV_RENDERER").map(String::as_str),
            Some("opengles3")
        );
        assert_eq!(
            plan.env.get("POJAVEXEC_EGL").map(String::as_str),
            Some("libEGL.so")
        );
        assert_eq!(
            plan.env.get("POJAV_NATIVEDIR").map(String::as_str),
            Some(plan.natives_dir.to_string_lossy().as_ref())
        );
        assert!(
            plan.classpath
                .iter()
                .all(|path| !path.to_string_lossy().contains("org/lwjgl")),
            "desktop LWJGL jars must not reach the Android classpath"
        );
        assert!(
            plan.classpath
                .iter()
                .any(|path| path.ends_with("lwjgl-android.jar"))
        );

        let joined = plan.jvm_args.join(" ");
        assert!(joined.contains("-Dos.name=Linux"));
        assert!(joined.contains("-Dos.version=Android-34"));
        assert!(joined.contains("-Djava.awt.headless=true"));
        assert!(joined.contains("-Dorg.lwjgl.opengl.libname=libgl4es.so"));
        assert!(joined.contains("-Dorg.lwjgl.egl.libname=libEGL.so"));
        assert!(joined.contains("-Dorg.lwjgl.vulkan.libname=libvulkan.so"));
        assert!(joined.contains("-Dglfwstub.initEgl=false"));
        assert!(joined.contains("-Duser.home="));
        let temporary = plan.game_dir.join("tmp");
        assert!(joined.contains(&format!("-Djna.tmpdir={}", temporary.display())));
        assert!(joined.contains(&format!("-Djava.io.tmpdir={}", temporary.display())));
        assert!(joined.contains(&format!(
            "-Dorg.lwjgl.system.SharedLibraryExtractPath={}",
            temporary.display()
        )));
        assert!(joined.contains(&format!(
            "-Dio.netty.native.workdir={}",
            temporary.display()
        )));
        assert!(
            !joined.contains(&format!("-Djna.tmpdir={}", plan.natives_dir.display())),
            "the read-only native directory must not win over the game temp directory"
        );
        assert!(joined.contains(&format!(
            "-Djava.library.path={}",
            plan.natives_dir.display()
        )));
        assert!(!joined.contains("-XstartOnFirstThread"));
        assert_eq!(
            plan.env.get("FOGRAIN_RENDERER").map(String::as_str),
            Some("gl4es")
        );
        assert_eq!(plan.env.get("LIBGL_ES").map(String::as_str), Some("3"));
        assert_eq!(
            plan.env.get("FOGRAIN_GL_LIB").map(String::as_str),
            Some("libgl4es.so")
        );
        assert_eq!(plan.env.get("LIBGL_GL").map(String::as_str), Some("31"));
        assert!(plan.env.contains_key("LD_LIBRARY_PATH"));

        // The argv the native launcher rebuilds must equal the plan's argv.
        let mut rebuilt = plan.jvm_args.clone();
        rebuilt.push(plan.main_class.clone());
        rebuilt.extend(plan.game_args.iter().cloned());
        assert_eq!(rebuilt, plan.args);
    }

    #[test]
    fn android_plan_applies_mobile_game_defaults_once() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.20.1", "1.20.1").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.20.1",
            include_str!("../tests/fixtures/versions/1.20.1.json"),
        );
        let game_dir = instance.game_dir(&layout);
        build_android_plan(&layout, &instance, "1.20.1");

        let options_path = game_dir.join("options.txt");
        let options = std::fs::read_to_string(&options_path).expect("options");
        assert!(options.contains("renderDistance:3"));
        assert!(options.contains("simulationDistance:5"));
        assert!(options.contains("graphicsMode:0"));
        assert!(options.contains("particles:2"));
        // The refresh rate is not capped by the launcher.
        assert!(!options.contains("maxFps"));

        // A later in-game change survives the next launch.
        std::fs::write(&options_path, "renderDistance:10\nfov:0.5\n").expect("edit");
        build_android_plan(&layout, &instance, "1.20.1");
        assert_eq!(
            std::fs::read_to_string(&options_path).expect("options"),
            "renderDistance:10\nfov:0.5\n"
        );
    }

    #[test]
    fn android_plan_rejects_a_missing_jvm_library() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.20.1", "1.20.1").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.20.1",
            include_str!("../tests/fixtures/versions/1.20.1.json"),
        );
        let resolved = crate::resolver::VersionResolver::new(
            Arc::new(Downloader::new(layout.root()).expect("downloader")),
            layout.clone(),
            MirrorTable::embedded().clone(),
            DownloadSource::Official,
            Region::RestOfWorld,
        )
        .resolve_local("1.20.1")
        .expect("resolve");
        let account = offline_session();
        let mut android = android_options(layout.root());
        android.jvm_library = layout.root().join("missing/libjvm.so");
        let error = LaunchPlan::build_android(
            &layout,
            &instance,
            &resolved,
            &account,
            &LaunchOptions::default(),
            &android,
        )
        .expect_err("missing jvm");
        assert_eq!(error.message_key, "error.launch.jvm_library");
    }

    #[test]
    fn renderer_normalization_pins_gl4es() {
        for id in ["", "GL4ES", "krypton", "zink", "unknown", "angle"] {
            assert_eq!(normalize_renderer(id), DEFAULT_ANDROID_RENDERER, "{id}");
        }
        assert_eq!(DEFAULT_ANDROID_RENDERER, "gl4es");
        let native = Path::new("/native");
        let game = Path::new("/game");
        assert_eq!(
            renderer_environment("zink", native, game)["FOGRAIN_RENDERER"],
            "gl4es"
        );
        assert_eq!(
            renderer_environment("krypton", native, game)["FOGRAIN_GL_LIB"],
            "libgl4es.so"
        );
    }

    #[test]
    fn android_plan_redacts_credentials_in_debug_and_display() {
        let (_directory, layout) = layout();
        let instance = Instance::create(&layout, "1.20.1", "1.20.1").expect("instance");
        install_fixture_version(
            &layout,
            &instance,
            "1.20.1",
            include_str!("../tests/fixtures/versions/1.20.1.json"),
        );
        let plan = build_android_plan(&layout, &instance, "1.20.1");
        let display = plan.display();
        assert!(display.contains("--accessToken ***"), "{display}");
        assert!(!display.contains("--accessToken 0"), "{display}");
        let debug = format!("{plan:?}");
        // The flag name stays; only its value is sensitive.
        assert!(!debug.contains("--accessToken\", \"0\""), "{debug}");
        assert!(!debug.contains("--clientId\", \"\""), "{debug}");
        assert!(debug.contains("***"));

        // The wire keeps the token because JLI_Launch needs it; it must not
        // be the place a UI or log reads it from.
        let wire = serde_json::to_value(plan.wire()).expect("wire");
        assert_eq!(wire["schema"], serde_json::json!(1));
        assert_eq!(wire["platform"], serde_json::json!("android"));
        assert!(wire["program"].is_null());
        assert!(wire["jvmArgs"].is_array());
        assert!(wire["gameArgs"].is_array());
    }
}
