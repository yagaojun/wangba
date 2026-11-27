# 网费记 (NetCafeTracker) — Material Design 3 Android 工程

基于 **Kotlin + Jetpack Compose + Material Design 3 (Material You 动态取色)** 开发的网吧名字与网费统计应用。

## 打包成 APK 的两种方式

### 方式一：GitHub Actions 云端一键生成 APK（无需安装 Android Studio）
1. 在 GitHub 新建一个仓库（公开或私有均可），将本压缩包解压后的全部文件上传到仓库根目录。
2. 打开仓库顶部的 **Actions** 页面，点击 **Build Android APK** → **Run workflow**。
3. 等待约 2–3 分钟构建完成后，在页面底部的 **Artifacts** 中即可直接下载 `NetCafeTracker-debug-apk`（内含 `app-debug.apk`），传到安卓手机安装即可。

### 方式二：使用 Android Studio 本地打包
1. 使用 **Android Studio (Ladybug 或更新版本)** 打开解压后的文件夹。
2. 等待 Gradle Sync 完成。
3. 点击顶部菜单 **Build → Build Bundle(s) / APK(s) → Build APK(s)**，生成的 APK 位于 `app/build/outputs/apk/debug/app-debug.apk`。
