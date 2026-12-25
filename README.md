# 雾雨启动器 · Fograin Launcher

[![CI](https://github.com/crystelf/fograin-launcher/actions/workflows/ci.yml/badge.svg)](https://github.com/crystelf/fograin-launcher/actions/workflows/ci.yml)

## 功能

- **版本安装**：正式版、快照、远古版本，共享 `versions/`、`libraries/`、`assets/`。
- **加载器**：Fabric、Quilt、Forge、NeoForge、OptiFine。Android 端通过内置 JVM 运行安装器处理器；Forge/NeoForge 可直接安装，启动适配仍在进行，Fabric/Quilt 可直接启动。
- **Java 运行时**：自动发现系统 JDK；缺失时按 Mojang 官方目录下载托管运行时（可关闭）。Android 内置 Java 21，覆盖 1.20 及以上的全部版本；需要 Java 17 的版本会在启动前自动下载（ghproxy 镜像），也可在运行时页手动管理。
- **实例**：独立游戏目录、内存/JVM 参数/分辨率覆盖、导入外部 `.minecraft`。
- **账户**：离线账户、第三方 Yggdrasil / authlib-injector 登录，多角色切换；离线名称支持自定义与重命名。
- **社区**：浏览、发帖、回复、附件与个人资料；登录后可选择将社区 ID 替换为离线游戏名称。
- **内容**：模组、资源包、光影、世界的启用/禁用、删除与更新检查；Modrinth 与 CurseForge（经 MCIM）下载。
- **整合包与数据包**：`.mrpack` / CurseForge / HMCL / MultiMC 导入与 `.mrpack` 导出；数据包按世界管理。
- **诊断**：`latest.log`、崩溃报告与 `hs_err` 分析，导出脱敏诊断包。
- **网络**：镜像源自动回退、断点续传、分段下载、内容寻址缓存。
- **更新提示**：启动时异步检查 GitHub Release，右下角提示新版本并跳转到发布页。
- **新手教程**：首次启动展示六步上手指引，包含用户名自定义与社区登录；可从主页菜单再次打开。
- **多语言**：简体中文、繁體中文、English、日本語。
- **Android 渲染器**：GL4ES。Krypton（NG-GL4ES）与 Vulkan（Zink + Turnip）暂时隐藏，待设备验证后恢复。

## 下载与安装

从 [Releases](https://github.com/crystelf/fograin-launcher/releases) 获取当前平台的安装包或便携版：

| 平台        | 产物              | 说明                                            |
|-----------|-----------------|-----------------------------------------------|
| Windows   | `.msi`          | Windows 10 及以上，安装后使用                         |
| Windows   | `.exe` 便携版      | 无需安装；首次启动在 exe 旁解压完整程序，目录不可写时用 `%LOCALAPPDATA%` |
| macOS     | `.dmg`          | Apple 芯片（arm64）                               |
| Linux     | `.deb`          | 需要 GTK 3 与 OpenGL                             |
| Android   | `.apk`          | Android 8.0（API 26）及以上，arm64，内置 Java 21（Java 17 按需下载） |

Windows 便携版只把程序文件解压到 exe 旁；账户、实例和设置仍保存在
`%APPDATA%\Fograin`，可用 `FOGRAIN_HOME` 改变数据目录。

macOS 首次打开需要在
「系统设置 → 隐私与安全性」里允许，或执行
`xattr -dr com.apple.quarantine /Applications/Fograin.app`；

Windows SmartScreen 需要选择「仍要运行」。


## 已知限制

- 暂不支持微软正版登陆，待应用审核通过后将支持。
- 暂不提供皮肤与披风管理；第三方皮肤由服务端与 authlib-injector 在游戏内处理。
- 目标平台为 Windows / macOS / Linux 桌面与 Android；不提供 iOS 与 Web 版本。

## 离线名称

离线名称可在账户面板中自定义和重命名，必须符合 Minecraft Java 版的 3–16 位字母、数字或下划线规则。

登录 Crystelf Lab 社区后，启动器会询问是否用社区 ID 替换当前离线名称；选择保留则不会修改。

## 从源码构建

需要 Rust 1.100、JDK 21 和（Android）Android SDK 37 / NDK 27。

```bash
cargo fmt --all -- --check
cargo clippy --workspace --all-targets -- -D warnings
cargo test --workspace

# 桌面端
./scripts/build-jni-desktop.sh
./apps/compose/gradlew -p apps/compose :desktop:run

# Android：默认只构建 arm64-v8a（Apple 芯片模拟器直接运行 arm64 镜像）
./scripts/fetch-android-runtime-deps.sh --abi arm64-v8a
./scripts/build-android.sh --debug --abi arm64-v8a
./apps/compose/gradlew -p apps/compose :android:assembleDebug -Pfograin.abi=arm64-v8a

# Intel 主机上的 x86_64 模拟器：UI-only 轻量包，不含内置 JRE 与游戏 classpath
./scripts/build-android.sh --emulator
./apps/compose/gradlew -p apps/compose :android:assembleDebug \
  -Pfograin.abi=x86_64 -Pfograin.slim=true
```

测试：`./apps/compose/gradlew -p apps/compose :shared:desktopTest :desktop:test`。
打包：`./apps/compose/gradlew -p apps/compose :desktop:packageDistributionForCurrentOS`（只能打当前系统的包）。

## 许可

[GPL-3.0-only](LICENSE)。第三方依赖遵循各自的许可；分发时请一并保留其许可声明。
启动器的实现思路部分参考 PCL / PCL.Core（Apache-2.0）与 HMCL / HMCLCore
（GPL-3.0），本项目为独立实现，并保留上述项目的开源许可。

## 反馈

问题与建议请提交到 [Issues](https://github.com/crystelf/fograin-launcher/issues)，附上启动器日志或诊断包可以帮助定位。
