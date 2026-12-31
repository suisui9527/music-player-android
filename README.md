# BOSS 音乐 (app.boss.musicplayer)

Android 音乐播放器：Jetpack Compose 界面 + Media3(ExoPlayer) 播放内核 + QuickJS 跑 LX 音源脚本。
本仓库是在原有 `app/src/main` 源码基础上补齐的完整 Gradle 工程，可直接交给 Android Studio 或 GitHub Actions 编译 APK。

## 工程结构

```
.
├── settings.gradle.kts            仓库源 + 模块声明
├── build.gradle.kts               根构建脚本（插件版本统一在此声明）
├── gradle.properties              JVM 内存 / AndroidX 开关
├── gradle/
│   ├── libs.versions.toml         版本目录（所有依赖版本集中管理）
│   └── wrapper/gradle-wrapper.properties   Gradle 8.14.9
├── app/
│   ├── build.gradle.kts           applicationId / minSdk / 依赖
│   ├── proguard-rules.pro         预留的 keep 规则（当前未开启混淆）
│   └── src/main/
│       ├── AndroidManifest.xml    权限、MainActivity、MediaSessionService
│       ├── assets/lx-shim.js      LX 音源运行时兼容层
│       ├── java/app/boss/musicplayer/...
│       └── res/                   app 名称、深色主题、自适应图标
└── .github/workflows/android-build.yml   推送即编译 APK
```

## 工具链（已在版本目录里锁死）

| 项 | 版本 | 说明 |
| --- | --- | --- |
| AGP | 8.13.2 | 支持的最高编译 API 为 36 |
| Gradle | 8.14.9 | AGP 8.13 要求 ≥ 8.13 |
| JDK | 17 | AGP 8.13 默认要求 |
| Kotlin | 2.5.0 | 含 Compose / Serialization 编译器插件 |
| compileSdk / targetSdk | 36 | |
| minSdk | 28 | Android 9 起 |
| applicationId | app.boss.musicplayer | |

依赖：Compose BOM 2026.06.01（ui 1.11.4 / material3 1.4.0）、material-icons-extended、Media3 1.11.2（exoplayer + session）、coil 2.7.0、okhttp 4.12.0、kotlinx-serialization-json 1.9.0、palette 1.1.0、quickjs-kt 1.1.5（`io.github.dokar3:quickjs-kt`）。

> 版本是按「compileSdk 36 能编译」选的：compose ui 1.12+ 与 core-ktx 1.19+ 都要求 compileSdk 37，而 AGP 8.13 只到 36，所以没有直接用最新版。要升到 37 需要一起把 AGP 换到 9.x。

## 本地编译

- **Android Studio**：直接 `Open` 本目录。工程里已有 `gradle/wrapper/gradle-wrapper.properties`，若提示缺少 wrapper，可在本机执行一次 `gradle wrapper --gradle-version 8.14.9` 生成 `gradlew` 与 wrapper jar，然后正常 Sync。
- **命令行**（已装 JDK 17 与 Android SDK 36）：

  ```bash
  gradle :app:assembleDebug           # 产物 app/build/outputs/apk/debug/app-debug.apk
  gradle :app:assembleRelease         # 产物 app/build/outputs/apk/release/app-release.apk
  ```

- `local.properties`（SDK 路径）不进仓库，由 Android Studio 或本机生成。

## GitHub Actions

`.github/workflows/android-build.yml`：

1. `push` 到 `main`/`master`、任何 PR、或手动 `Run workflow` → 编译 debug + release 两个 APK；
2. 产物上传为 Artifact（名称 `boss-musicplayer-apk-<构建号>`，保留 30 天）；
3. 推送 `v*` 标签（如 `git tag v1.0.0 && git push --tags`）时，额外把 APK 附到 GitHub Release。

`VERSION_CODE` 用 workflow 的构建号自动递增，`VERSION_NAME` 形如 `1.0.12`；本地编译时默认 `1` / `1.0.0`。

## 签名

release 目前使用 debug 签名（`signingConfig = signingConfigs.getByName("debug")`），目的是 CI 出来的 APK 能直接装到手机上测试。
要换成自己的正式签名，在 `app/build.gradle.kts` 里加一个 `signingConfigs { create("release") { ... } }` 并读 `keystore.properties`（该文件已在 `.gitignore` 中），再把 release 的 `signingConfig` 指过去；CI 里则用 Repository secrets 注入 keystore。

## 两个需要知道的点

- `AndroidManifest.xml` 里开了 `android:usesCleartextTraffic="true"`：音源脚本可能返回 `http://` 的音频直链，关掉会播不了。上架应用商店时这一项要按平台要求处理。
- 当前 release 关闭了 R8（`isMinifyEnabled = false`）：QuickJS 的反射绑定和 kotlinx.serialization 容易被裁掉，等真机跑通再开混淆更稳，`proguard-rules.pro` 里已经放好必需的 keep 规则。

## 状态

工程骨架、Manifest、资源、CI 均已补齐；本机没有 JDK 17 与 Android SDK，**没有在本地实机编译验证**，编译结论以 Actions 第一次运行日志为准。若首次构建报版本解析或 API 变更错误，改 `gradle/libs.versions.toml` 一处即可，不用动业务代码。
