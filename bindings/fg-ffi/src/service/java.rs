use fg_java::AndroidPackManager;

use super::helpers::*;
use super::params::*;
use super::*;

impl Service {
    pub(super) async fn java_list(&self) -> Result<Value> {
        let config = self.config()?;
        let supported = fg_core::Platform::detect() == fg_core::Platform::Android
            || !fg_java::host_platforms().is_empty();
        Ok(json!({
            "runtimes": self.java_rows()?,
            "autoDownload": config.java.auto_download,
            "supported": supported,
            "platform": fg_core::Platform::detect().id(),
            "hostArch": JavaArch::host().to_string(),
        }))
    }

    pub(super) async fn java_catalog(&self) -> Result<Value> {
        let config = self.config()?;
        let supported = fg_core::Platform::detect() == fg_core::Platform::Android
            || !fg_java::host_platforms().is_empty();
        let manager = self.java_manager()?;
        let installed = manager.installed();
        let candidates = manager.catalog().await?;
        let rows: Vec<JavaCatalogRow> = candidates
            .into_iter()
            .map(|candidate| {
                let hit = installed.iter().find(|runtime| {
                    runtime.marker.major == candidate.major && runtime.marker.arch == candidate.arch
                });
                JavaCatalogRow {
                    runtime_id: fg_java::sanitize_id(&candidate.runtime_id()),
                    major: candidate.major,
                    component: candidate.component,
                    version: candidate.version,
                    arch: candidate.arch.to_string(),
                    platform: candidate.platform,
                    fallback: candidate.fallback,
                    installed: hit.is_some(),
                    installed_version: hit.map(|runtime| runtime.marker.version.clone()),
                }
            })
            .collect();
        Ok(json!({
            "versions": rows,
            "autoDownload": config.java.auto_download,
            "supported": supported,
            "platform": fg_core::Platform::detect().id(),
            "hostArch": JavaArch::host().to_string(),
        }))
    }

    pub(super) async fn java_install(self: &Arc<Self>, params: &Value) -> Result<Value> {
        let request: JavaInstallRequest = from_value(params)?;
        if request.major == 0 {
            return Err(Error::with_detail(
                ErrorKind::InvalidInput,
                "error.java.runtime_major",
                "major must be positive",
            ));
        }
        let name = format!("java:{}", request.major);
        if let Some((task_id, runtime_id)) = self.running_java_task(&name) {
            return Ok(json!({
                "taskId": task_id,
                "runtimeId": runtime_id,
                "existing": true,
            }));
        }

        let manager = Arc::new(self.java_manager()?);
        let component = non_empty(request.component.as_deref());
        let candidate = manager
            .candidate(request.major, component.as_deref())
            .await?;
        let plan = manager.plan(&candidate).await?;
        plan.save(&self.root)?;
        let runtime_id = plan.id.clone();
        let summary = json!({
            "runtimeId": runtime_id,
            "major": plan.major,
            "component": plan.component,
            "version": plan.version,
            "files": plan.files.len(),
            "totalBytes": plan.total_bytes,
        });
        let graph = manager.graph(plan);
        let control = Control::new();
        let java_replay = TaskReplay {
            method: "java.install",
            params: json!({
                "major": request.major,
                "component": request.component,
            }),
        };
        let task_id = self.queue_task(
            &name,
            control.clone(),
            graph,
            Some(runtime_id.clone()),
            Some(java_replay),
        );
        self.runtime
            .spawn(self.clone().watch_task(task_id.clone(), control, name));
        Ok(json!({
            "taskId": task_id,
            "runtimeId": runtime_id,
            "existing": false,
            "major": summary["major"],
            "component": summary["component"],
            "version": summary["version"],
            "files": summary["files"],
            "totalBytes": summary["totalBytes"],
        }))
    }

    pub(super) async fn java_remove(&self, params: &Value) -> Result<Value> {
        let request: JavaRemoveRequest = from_value(params)?;
        let id = request.id.trim();
        if id.is_empty() {
            return Err(Error::new(ErrorKind::InvalidInput, "error.java.runtime_id"));
        }
        let manager = self.java_manager()?;
        if let Some(existing) = self.session.lock().expect("session poisoned").as_ref()
            && existing
                .finished
                .lock()
                .expect("exit slot poisoned")
                .is_none()
        {
            return Err(Error::with_detail(
                ErrorKind::Conflict,
                "error.java.runtime_in_use",
                format!("game {} is running", existing.instance_id),
            ));
        }
        if self
            .tasks
            .lock()
            .expect("task queue poisoned")
            .iter()
            .any(|task| {
                task.runtime_id.as_deref() == Some(id)
                    && !task.graph.progress().is_complete()
                    && !task.control.is_stopped()
            })
        {
            return Err(Error::with_detail(
                ErrorKind::Conflict,
                "error.java.runtime_in_use",
                format!("{id} is still being installed"),
            ));
        }
        let marker = manager.remove(id)?;
        Ok(json!({ "ok": true, "id": marker.id }))
    }

    pub(super) async fn java_policy_set(&self, params: &Value) -> Result<Value> {
        let Some(auto_download) = params.get("autoDownload").and_then(Value::as_bool) else {
            return Err(Error::new(ErrorKind::InvalidInput, "error.rpc.params"));
        };
        let mut config = self.config()?;
        config.java.auto_download = auto_download;
        config::write_config(&self.root, &config)?;
        Ok(json!({ "autoDownload": auto_download }))
    }

    /// Android runtime pack list: installed markers plus the index entries for
    /// this device ABI.
    ///
    /// An empty or unreachable index is reported as `indexError` instead of
    /// failing the whole Java page; the installed list still renders.
    pub(super) async fn runtime_pack_list(&self) -> Result<Value> {
        let config = self.config()?;
        let manager = self.android_pack_manager()?;
        let installed = manager.installed();
        let index_url = effective_pack_index(&config);
        let mut index_error = None;
        let mut available = Vec::new();
        if index_url.is_empty() {
            index_error = Some("error.java.android_index_unset".to_string());
        } else {
            match manager.index(&index_url).await {
                Ok(index) => {
                    available = index
                        .for_arch(JavaArch::host())
                        .into_iter()
                        .map(|pack| android_pack_row(pack, &installed))
                        .collect();
                }
                Err(error) => {
                    tracing::warn!(%error, "android runtime index unavailable");
                    index_error = Some(error.message_key);
                }
            }
        }
        Ok(json!({
            "packIndexUrl": index_url,
            "available": available,
            "installed": installed
                .iter()
                .map(|marker| android_pack_marker_row(marker, self.layout.root()))
                .collect::<Vec<_>>(),
            "indexError": index_error,
            "supported": fg_core::Platform::detect() == fg_core::Platform::Android,
        }))
    }

    /// Queues the download and extraction of one Android runtime pack.
    pub(super) async fn runtime_pack_install(self: &Arc<Self>, params: &Value) -> Result<Value> {
        let request: RuntimePackInstallRequest = from_value(params)?;
        let id = request.id.trim();
        if id.is_empty() {
            return Err(Error::new(
                ErrorKind::InvalidInput,
                "error.java.android_pack_id",
            ));
        }
        let config = self.config()?;
        let index_url = request
            .index_url
            .as_deref()
            .map(str::trim)
            .filter(|value| !value.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| effective_pack_index(&config));
        let manager = Arc::new(self.android_pack_manager()?);
        let index = manager.index(&index_url).await?;
        let pack = index
            .packs
            .iter()
            .find(|pack| pack.id == id)
            .cloned()
            .ok_or_else(|| {
                Error::with_detail(
                    ErrorKind::NotFound,
                    "error.java.android_pack_missing",
                    id.to_string(),
                )
            })?;
        let name = format!("android-runtime:{}", pack.id);
        if let Some((task_id, runtime_id)) = self.running_java_task(&name) {
            return Ok(json!({
                "taskId": task_id,
                "packId": runtime_id,
                "existing": true,
            }));
        }

        let control = Control::new();
        let mut builder = TaskGraph::builder(name.clone());
        let install_manager = Arc::clone(&manager);
        let install_pack = pack.clone();
        builder.task("android.runtime", 1, move |cx| {
            let manager = Arc::clone(&install_manager);
            let pack = install_pack.clone();
            async move { manager.install(&pack, &cx).await.map(|_| ()) }
        });
        let graph = builder.build();
        let replay = TaskReplay {
            method: "runtime.pack.install",
            params: json!({ "id": pack.id, "indexUrl": index_url }),
        };
        let task_id = self.queue_task(
            &name,
            control.clone(),
            graph,
            Some(pack.id.clone()),
            Some(replay),
        );
        self.runtime
            .spawn(self.clone().watch_task(task_id.clone(), control, name));
        Ok(json!({
            "taskId": task_id,
            "packId": pack.id,
            "major": pack.major,
            "arch": pack.arch.to_string(),
            "version": pack.version,
            "size": pack.size,
            "existing": false,
        }))
    }

    /// Deletes an installed Android runtime pack.
    pub(super) async fn runtime_pack_remove(&self, params: &Value) -> Result<Value> {
        let request: RuntimePackRemoveRequest = from_value(params)?;
        let id = request.id.trim();
        if id.is_empty() {
            return Err(Error::new(
                ErrorKind::InvalidInput,
                "error.java.android_pack_id",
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
                "error.java.runtime_in_use",
                format!("game {} is running", existing.instance_id),
            ));
        }
        if self
            .tasks
            .lock()
            .expect("task queue poisoned")
            .iter()
            .any(|task| {
                task.runtime_id.as_deref() == Some(id)
                    && !task.graph.progress().is_complete()
                    && !task.control.is_stopped()
            })
        {
            return Err(Error::with_detail(
                ErrorKind::Conflict,
                "error.java.runtime_in_use",
                format!("{id} is still being installed"),
            ));
        }
        let marker = self.android_pack_manager()?.remove(id)?;
        Ok(json!({ "ok": true, "id": marker.id }))
    }

    /// Ensures an exact Android runtime major is installed, downloading the
    /// published pack when the APK does not bundle it.
    ///
    /// Java 17 is no longer shipped in the APK: a version that requires it gets
    /// the runtime from the release index (ghproxy-mirrored) instead of
    /// silently launching on the bundled Java 21. An empty result means the
    /// caller should use whatever runtime is already available; `auto_download`
    /// being off is the normal reason.
    pub(super) async fn ensure_android_pack(
        &self,
        major: u32,
        arch: JavaArch,
    ) -> Result<Option<fg_java::AndroidPackMarker>> {
        let config = self.config()?;
        if !config.java.auto_download {
            return Ok(None);
        }
        let manager = self.android_pack_manager()?;
        if let Some(marker) = manager
            .installed()
            .into_iter()
            .find(|marker| marker.major == major && marker.arch.is_compatible(arch))
            && fg_java::android_jvm_library(&marker.home_dir(self.layout.root())).is_some()
        {
            return Ok(Some(marker));
        }
        let index_url = effective_pack_index(&config);
        if index_url.is_empty() {
            return Ok(None);
        }
        let index = manager.index(&index_url).await?;
        let pack = index.select(arch, major)?;
        tracing::info!(
            major,
            arch = %arch,
            pack = %pack.id,
            "downloading the Android runtime required by the launch"
        );
        let marker = manager.ensure_installed(pack).await?;
        Ok(Some(marker))
    }

    fn android_pack_manager(&self) -> Result<AndroidPackManager> {
        let config = self.config()?;
        Ok(AndroidPackManager::new(
            self.layout.root().to_path_buf(),
            self.downloader.clone(),
            self.table.clone(),
            config.download.source,
            self.region,
        ))
    }

    /// Returns a matching runtime, downloading the official one first when
    /// `[java] auto_download` is on and nothing suitable is installed.
    ///
    /// `require_arch` is set for Apple Silicon legacy versions: those need an
    /// x86_64 Java 8 under Rosetta, so an arm64 runtime must not satisfy the
    /// check even when its major matches.
    pub(super) async fn ensure_java(
        self: &Arc<Self>,
        required: u32,
        component: Option<&str>,
        arch: JavaArch,
        require_arch: bool,
    ) -> Result<fg_java::JavaSelection> {
        let requirement = fg_java::JavaRequirement::new(required, arch, require_arch);
        let runtimes = discover_java(&self.layout).await;
        let selection = fg_java::select_available(&runtimes, requirement);
        if let Ok(selection) = &selection {
            return Ok(selection.clone());
        }

        if !self.config()?.java.auto_download {
            return selection;
        }

        let manager = Arc::new(self.java_manager()?);
        let name = format!("java:{required}");
        if let Some((task_id, _)) = self.running_java_task(&name) {
            self.wait_task(&task_id).await?;
            // The running task may have installed a different architecture
            // than a legacy launch needs (for example arm64 Java 17 from the
            // management page while 1.18 needs x86_64). Re-check before
            // trusting it.
            let runtimes = discover_java(&self.layout).await;
            if let Ok(selection) = fg_java::select_available(&runtimes, requirement) {
                return Ok(selection);
            }
        }
        let candidate = manager.candidate_for(required, component, arch).await?;
        let plan = manager.plan(&candidate).await?;
        plan.save(&self.root)?;
        let runtime_id = plan.id.clone();
        let graph = manager.graph(plan);
        let control = Control::new();
        let java_replay = TaskReplay {
            method: "java.install",
            params: json!({
                "major": required,
                "component": component,
            }),
        };
        let task_id = self.queue_task(
            &name,
            control.clone(),
            graph,
            Some(runtime_id),
            Some(java_replay),
        );
        self.runtime
            .spawn(self.clone().watch_task(task_id.clone(), control, name));
        self.wait_task(&task_id).await?;
        let runtimes = discover_java(&self.layout).await;
        let selection = fg_java::select(&runtimes, required, arch)?;
        fg_java::verify_downloaded(&selection, requirement)?;
        Ok(selection)
    }
}

/// Android falls back to the index published with the release. Desktop builds
/// keep the literal config value so the offline service tests still exercise
/// the "index unset" path.
fn effective_pack_index(config: &fg_core::LauncherConfig) -> String {
    if cfg!(target_os = "android") && config.android.pack_index_url.trim().is_empty() {
        fg_core::DEFAULT_ANDROID_PACK_INDEX.to_string()
    } else {
        config.android.pack_index_url.trim().to_string()
    }
}

fn android_pack_row(
    pack: &fg_java::AndroidPack,
    installed: &[fg_java::AndroidPackMarker],
) -> Value {
    let hit = installed.iter().find(|marker| marker.id == pack.id);
    json!({
        "id": pack.id,
        "major": pack.major,
        "arch": pack.arch.to_string(),
        "version": pack.version,
        "url": pack.url,
        "size": pack.size,
        "license": pack.license,
        "installed": hit.is_some(),
        "installedVersion": hit.map(|marker| marker.version.clone()),
    })
}

fn android_pack_marker_row(marker: &fg_java::AndroidPackMarker, root: &std::path::Path) -> Value {
    json!({
        "id": marker.id,
        "major": marker.major,
        "arch": marker.arch.to_string(),
        "version": marker.version,
        "home": marker.home,
        "path": marker.home_dir(root).display().to_string(),
        "bundled": false,
        "installedAtMs": marker.installed_at_ms,
        "sizeBytes": marker.size_bytes,
        "license": marker.license,
        "source": marker.source,
    })
}
