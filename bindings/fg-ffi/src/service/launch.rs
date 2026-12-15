use std::path::{Path, PathBuf};

use fg_core::{Error, ErrorKind, Platform};
use fg_game::launch::{AndroidLaunchOptions, LaunchPlan, normalize_renderer};
use fg_game::version::ResolvedVersion;

use super::helpers::*;
use super::params::*;
use super::*;

/// Session watcher: forwards log lines, honours the stop request and records
/// play seconds once the game exits.
async fn run_session(
    state: SessionState,
    process: GameProcess,
    events: Arc<EventQueue>,
    layout: Layout,
) {
    let mut logs = process.subscribe();
    let log_events = events.clone();
    let instance_id = state.instance_id.clone();
    let log_task = tokio::spawn(async move {
        loop {
            match logs.recv().await {
                Ok(GameEvent::Line { text, .. }) => {
                    log_events.push_game_line(&instance_id, &text);
                }
                Ok(GameEvent::WindowReady) => {
                    log_events.push_game_window_ready(&instance_id);
                }
                Ok(_) => {}
                Err(tokio::sync::broadcast::error::RecvError::Lagged(n)) => {
                    tracing::warn!(target: "fg_ffi", "dropped {n} game log lines");
                }
                Err(tokio::sync::broadcast::error::RecvError::Closed) => break,
            }
        }
    });

    // `wait_with_kill` owns the child handle, so a stop request is delivered as
    // a future instead of racing a log receiver. Without this waiter a clean
    // exit or a requested stop never produced `game.exited`, leaving
    // `play_seconds` stale and the UI's stop button stuck.
    let stop = state.stop.clone();
    let exit = process
        .wait_with_kill(async move { stop.notified().await })
        .await;
    let _ = log_task.await;

    match exit {
        Ok(game_exit) => {
            finish_session(&state, game_exit.code, events, layout).await;
        }
        Err(error) => {
            tracing::warn!(
                target: "fg_ffi",
                "session watcher failed for {}: {error}",
                state.instance_id
            );
            finish_session(&state, None, events, layout).await;
        }
    }
}

async fn finish_session(
    state: &SessionState,
    code: Option<i32>,
    events: Arc<EventQueue>,
    layout: Layout,
) {
    let seconds = state.started.elapsed().as_secs();
    if let Ok(mut instance) = Instance::load(&layout, &state.instance_id) {
        instance.record_session(seconds);
        let _ = instance.save(&layout);
    }
    events.push_game_exited(&state.instance_id, code, seconds);
    *state.finished.lock().expect("exit slot poisoned") = Some(json!({
        "running": false,
        "finished": {
            "instanceId": state.instance_id,
            "exitCode": code,
            "playSeconds": seconds,
        },
    }));
}

impl Service {
    pub(super) async fn launch_start(self: &Arc<Self>, params: &Value) -> Result<Value> {
        let request: LaunchStartRequest = from_value(params)?;
        // Android has no `java` executable and must not start a child process:
        // the host writes a plan and boots the embedded JVM in `:game`.
        if Platform::detect() == Platform::Android {
            return Err(Error::new(
                ErrorKind::Unsupported,
                "error.launch.android_requires_plan",
            ));
        }
        if let Some(existing) = self.session.lock().expect("session poisoned").as_ref()
            && existing
                .finished
                .lock()
                .expect("exit slot poisoned")
                .is_none()
        {
            return Err(Error::with_detail(
                ErrorKind::Conflict,
                "error.launch.already_running",
                format!("instance {} is still running", existing.instance_id),
            ));
        }
        let plan = self
            .build_launch_plan(
                &request.instance_id,
                request.account_id.as_deref(),
                request.username.as_deref(),
            )
            .await?;
        let process = GameProcess::spawn(&plan)?;
        let pid = process.pid();
        let events = self.events.clone();
        events.push_game_started(&request.instance_id, pid);

        let state = SessionState {
            instance_id: request.instance_id.clone(),
            pid,
            started: std::time::Instant::now(),
            stop: Arc::new(tokio::sync::Notify::new()),
            finished: Arc::new(Mutex::new(None)),
        };
        let watcher_state = state.clone();
        let layout = self.layout.clone();
        self.runtime.spawn(async move {
            run_session(watcher_state, process, events, layout).await;
        });

        *self.session.lock().expect("session poisoned") = Some(SessionHandle {
            instance_id: state.instance_id,
            pid: state.pid,
            stop: state.stop.clone(),
            finished: state.finished.clone(),
        });
        Ok(json!({ "pid": pid }))
    }

    /// Builds a launch plan without spawning or booting anything.
    ///
    /// Desktop returns a `program` + argv; Android returns the embedded-runtime
    /// fields (`jvmLibrary`, `jliLibrary`, `jvmArgs`, `gameArgs`) and no
    /// `program`. The response is part of the ABI: `LauncherGameHost` writes it
    /// to a private plan file and `GameActivity` reads it back.
    pub(super) async fn launch_plan(self: &Arc<Self>, params: &Value) -> Result<Value> {
        let request: LaunchPlanRequest = from_value(params)?;
        let plan = self.plan_for_request(&request).await?;
        Ok(json!({
            "plan": plan.wire(),
            "warnings": plan_warnings(&plan),
        }))
    }

    /// Records an Android session that ran in the `:game` process.
    ///
    /// The launcher process stays alive while the game runs, so the play time,
    /// exit code and log path are produced by `GameActivity` and reported here
    /// once it finishes. Desktop sessions keep using the watcher in
    /// [`Service::launch_start`].
    pub(super) async fn session_report(&self, params: &Value) -> Result<Value> {
        let request: SessionReportRequest = from_value(params)?;
        let mut instance = Instance::load(&self.layout, &request.instance_id)?;
        instance.record_session(request.play_seconds);
        instance.save(&self.layout)?;
        self.events.push_game_exited(
            &request.instance_id,
            request.exit_code,
            request.play_seconds,
        );
        Ok(json!({
            "ok": true,
            "instanceId": request.instance_id,
            "exitCode": request.exit_code,
            "playSeconds": request.play_seconds,
            "logPath": request.log_path,
            "renderer": request.renderer,
        }))
    }

    pub(super) async fn launch_status(&self) -> Result<Value> {
        let session = self.session.lock().expect("session poisoned").clone();
        Ok(json!({
            "running": session.is_some(),
            "instanceId": session.as_ref().map(|session| session.instance_id.clone()),
            "pid": session.as_ref().and_then(|session| session.pid),
        }))
    }

    pub(super) async fn session_wait(&self) -> Result<Value> {
        let session = self.session.lock().expect("session poisoned").clone();
        let Some(session) = session else {
            return Ok(json!({ "running": false, "finished": null }));
        };
        if let Some(finished) = session.finished.lock().expect("exit slot poisoned").clone() {
            *self.session.lock().expect("session poisoned") = None;
            return Ok(finished);
        }
        Ok(json!({
            "running": true,
            "instanceId": session.instance_id,
            "pid": session.pid,
        }))
    }

    pub(super) async fn session_stop(&self, params: &Value) -> Result<Value> {
        let request: SessionStopRequest = from_value(params)?;
        let Some(session) = self.session.lock().expect("session poisoned").clone() else {
            return Ok(json!({ "stopped": false }));
        };
        if let Some(id) = request.instance_id
            && id != session.instance_id
        {
            return Ok(json!({ "stopped": false }));
        }
        session.stop.notify_one();
        Ok(json!({ "stopped": true }))
    }

    pub(super) async fn game_log_recent(&self, params: &Value) -> Result<Value> {
        let request: GameLogRequest = from_value(params)?;
        let lines = self
            .events
            .recent_game_lines(&request.instance_id, request.limit.clamp(1, 500));
        Ok(json!({ "lines": lines }))
    }

    /// Desktop plan: resolves the version and the Java runtime, then builds a
    /// spawnable command.
    pub(super) async fn build_launch_plan(
        self: &Arc<Self>,
        instance_id: &str,
        account_id: Option<&str>,
        username: Option<&str>,
    ) -> Result<LaunchPlan> {
        let (instance, resolved, java, session) = self
            .resolve_launch_inputs(
                instance_id,
                account_id,
                username,
                JavaArch::host(),
                None,
                &[],
            )
            .await?;
        LaunchPlan::build(
            &self.layout,
            &instance,
            &resolved,
            &java,
            &session,
            &LaunchOptions::default(),
        )
    }

    async fn plan_for_request(self: &Arc<Self>, request: &LaunchPlanRequest) -> Result<LaunchPlan> {
        let arch = request
            .arch
            .as_deref()
            .map(JavaArch::parse)
            .filter(|arch| *arch != JavaArch::Unknown)
            .unwrap_or_else(JavaArch::host);
        let (instance, resolved, java, session) = self
            .resolve_launch_inputs(
                &request.instance_id,
                request.account_id.as_deref(),
                request.username.as_deref(),
                arch,
                request.java_home.as_deref().map(Path::new),
                &request.java_homes,
            )
            .await?;
        if Platform::detect() == Platform::Android {
            if resolved
                .raw
                .main_class
                .as_deref()
                .is_some_and(|main| main.contains("BootstrapLauncher"))
            {
                return Err(Error::new(
                    ErrorKind::Unsupported,
                    "error.launch.forge_unsupported",
                ));
            }
            let android = self.android_options(request, &instance, &java, arch)?;
            LaunchPlan::build_android(
                &self.layout,
                &instance,
                &resolved,
                &session,
                &LaunchOptions::default(),
                &android,
            )
        } else {
            LaunchPlan::build(
                &self.layout,
                &instance,
                &resolved,
                &java,
                &session,
                &LaunchOptions::default(),
            )
        }
    }

    /// Resolves an instance, its version, the Java runtime and the auth session.
    ///
    /// Shared by the desktop spawn path and `launch.plan` so both platforms
    /// select the same runtime and account.
    async fn resolve_launch_inputs(
        self: &Arc<Self>,
        instance_id: &str,
        account_id: Option<&str>,
        username: Option<&str>,
        arch: JavaArch,
        java_home_override: Option<&Path>,
        android_java_homes: &[JavaHomeCandidate],
    ) -> Result<(Instance, ResolvedVersion, JavaRuntime, AuthSession)> {
        let manager = self.manager();
        let instance = manager.load(instance_id)?;
        let globals = self.config()?.game;
        let merged = Instance {
            overrides: fg_game::manager::overrides_for_launch(&instance, &globals),
            ..instance
        };
        let version_id = merged.version_id().to_string();
        let resolved = self
            .resolver()?
            .resolve_local(&version_id)
            .map_err(|error| {
                if error.kind == ErrorKind::NotFound {
                    Error::with_detail(
                        ErrorKind::NotFound,
                        "error.launch.not_installed",
                        format!("{version_id} is not installed"),
                    )
                } else {
                    error
                }
            })?;

        // Java 17 is no longer bundled in the APK. When a version requires it,
        // fetch the published pack before planning instead of silently using
        // the bundled Java 21 (Forge 1.20.1 expects 17). A failed download is
        // non-fatal: `select_android_java` still falls back to a newer runtime.
        let mut android_homes = android_java_homes.to_vec();
        if java_home_override.is_none()
            && Platform::detect() == Platform::Android
            && resolved.java_major >= ANDROID_PACK_MIN_MAJOR
            && !has_exact_android_java(&android_homes, resolved.java_major)
        {
            match self.ensure_android_pack(resolved.java_major, arch).await {
                Ok(Some(marker)) => {
                    let home = marker.home_dir(self.layout.root());
                    android_homes.push(JavaHomeCandidate {
                        home: home.display().to_string(),
                        major: marker.major,
                    });
                }
                Ok(None) => {}
                Err(error) => tracing::warn!(
                    major = resolved.java_major,
                    %error,
                    "automatic Android Java download failed; using an installed runtime"
                ),
            }
        }

        // An explicit instance/global Java path always wins; only the automatic
        // path downloads a runtime. This is what makes the Java picker in the
        // instance settings sheet effective.
        let java = if let Some(path) = java_home_override {
            // A runtime bundled with the APK (or explicitly staged) wins over
            // the selection/download path. This keeps `launch.plan` offline.
            explicit_java(path)?
        } else if let Some(candidate) = select_android_java(&android_homes, resolved.java_major)? {
            candidate
        } else if let Some(path) = merged.java() {
            explicit_java(path)?
        } else {
            let legacy_x64 = cfg!(target_os = "macos")
                && JavaArch::host() == JavaArch::Arm64
                && fg_game::launch::needs_x86_64_java(&resolved.base_id);
            self.ensure_java(
                resolved.java_major,
                resolved.java_component(),
                if legacy_x64 { JavaArch::X86_64 } else { arch },
                legacy_x64,
            )
            .await?
            .runtime
        };
        let session = self.resolve_auth_session(account_id, username).await?;
        Ok((merged, resolved, java, session))
    }

    /// Android plan options derived from the request and the config.
    fn android_options(
        &self,
        request: &LaunchPlanRequest,
        instance: &Instance,
        java: &JavaRuntime,
        arch: JavaArch,
    ) -> Result<AndroidLaunchOptions> {
        let config = self.config()?;
        // `resolve_launch_inputs` already resolved the explicit/bundled
        // runtime; using `java.home` keeps the plan and the JVM library from
        // the same pack.
        let java_home = java.home.clone();
        let jvm_library = fg_java::android_jvm_library(&java_home).ok_or_else(|| {
            Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.jvm_library",
                format!("{} has no lib/server/libjvm.so", java_home.display()),
            )
        })?;
        let jli_library = fg_java::android_jli_library(&java_home);
        let native_library_dir = request
            .native_library_dir
            .as_deref()
            .map(PathBuf::from)
            .unwrap_or_else(|| java_home.join("lib"));
        let extra_classpath = request.extra_classpath.iter().map(PathBuf::from).collect();
        let renderer = request
            .renderer
            .as_deref()
            .map(str::trim)
            .filter(|value| !value.is_empty())
            .map_or_else(|| config.android.renderer.clone(), str::to_string);
        Ok(AndroidLaunchOptions {
            arch,
            api_level: request.api_level,
            renderer: normalize_renderer(&renderer).to_string(),
            extra_classpath,
            native_library_dir,
            java_home,
            jvm_library,
            jli_library,
            log_file: self
                .layout
                .game_dir(&instance.id)
                .join("logs")
                .join("latest.log"),
        })
    }
}

/// Oldest Java major the published Android runtime index provides. Versions
/// below it keep using the bundled Java 21 rather than attempting a download
/// that cannot exist.
const ANDROID_PACK_MIN_MAJOR: u32 = 17;

/// Whether any Android home already provides exactly `required`.
fn has_exact_android_java(homes: &[JavaHomeCandidate], required: u32) -> bool {
    homes.iter().any(|candidate| {
        let home = Path::new(candidate.home.trim());
        if fg_java::android_jvm_library(home).is_none() {
            return false;
        }
        let major = fg_java::JavaRuntime::from_home(home, fg_java::JavaSource::ExtraRoot)
            .and_then(|runtime| runtime.major())
            .unwrap_or(candidate.major);
        major == required
    })
}

/// Picks the smallest embedded runtime that satisfies the version's Java
/// requirement.
///
/// A device that ships only Java 21 can still launch 1.20.1, and a device with
/// both 17 and 21 uses 17 for 1.20.1 (Forge 1.20.1 is happiest there) and 21
/// for 1.20.5+. Returning an error here is deliberate: launching a 1.21 game
/// on Java 17 only moves the failure into the JVM.
fn select_android_java(
    homes: &[JavaHomeCandidate],
    required: u32,
) -> Result<Option<fg_java::JavaRuntime>> {
    if homes.is_empty() {
        return Ok(None);
    }
    let mut available = Vec::new();
    let mut best: Option<(u32, fg_java::JavaRuntime)> = None;
    for candidate in homes {
        let home = Path::new(candidate.home.trim());
        if home.as_os_str().is_empty() {
            continue;
        }
        // The bundled packs contain `bin/java` (an Android ELF), so
        // `JavaRuntime::from_home` may classify them as desktop. The launch
        // contract is the presence of `lib/server/libjvm.so`, not the kind.
        if fg_java::android_jvm_library(home).is_none() {
            continue;
        }
        let Some(runtime) = fg_java::JavaRuntime::from_home(home, fg_java::JavaSource::ExtraRoot)
        else {
            return Err(Error::with_detail(
                ErrorKind::NotFound,
                "error.launch.java_home",
                format!("{} has no lib/server/libjvm.so", home.display()),
            ));
        };
        let major = runtime.major().unwrap_or(candidate.major);
        available.push(major);
        if major >= required && best.as_ref().is_none_or(|(current, _)| major < *current) {
            best = Some((major, runtime));
        }
    }
    if let Some((_, runtime)) = best {
        return Ok(Some(runtime));
    }
    Err(Error::with_detail(
        ErrorKind::Unsupported,
        "error.launch.java_required",
        format!("Java {required} is required; available: {available:?}"),
    ))
}

/// Non-fatal plan issues the Android host should surface.
fn plan_warnings(plan: &LaunchPlan) -> Vec<String> {
    let mut warnings = Vec::new();
    if plan.platform.is_android() && plan.jli_library.is_none() {
        warnings.push("error.launch.jli_missing".to_string());
    }
    warnings
}

#[cfg(test)]
mod tests {
    use std::fs;

    use super::*;

    fn runtime_home(root: &Path, name: &str, java_version: &str) -> PathBuf {
        let home = root.join(name);
        fs::create_dir_all(home.join("lib/server")).expect("lib");
        fs::write(home.join("lib/server/libjvm.so"), b"jvm").expect("jvm");
        fs::write(
            home.join("release"),
            format!("JAVA_VERSION=\"{java_version}\"\nOS_ARCH=\"aarch64\"\n"),
        )
        .expect("release");
        home
    }

    fn candidate(home: PathBuf, major: u32) -> JavaHomeCandidate {
        JavaHomeCandidate {
            home: home.display().to_string(),
            major,
        }
    }

    #[test]
    fn exact_android_runtime_must_match_the_release_major() {
        let directory = tempfile::tempdir().expect("tempdir");
        let java17 = runtime_home(directory.path(), "jre17-arm64", "17.0.12");
        let java21 = runtime_home(directory.path(), "jre21", "21.0.9");

        assert!(has_exact_android_java(&[candidate(java17.clone(), 17)], 17));
        assert!(!has_exact_android_java(&[candidate(java21, 21)], 17));
        // A path without libjvm.so must not satisfy the check even if the
        // directory name says otherwise.
        let empty = directory.path().join("jre17-empty");
        fs::create_dir_all(&empty).expect("empty");
        assert!(!has_exact_android_java(&[candidate(empty, 17)], 17));
    }
}
