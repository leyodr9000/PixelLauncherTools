# Pixel 任务栏与 Dock

Pixel Launcher Tools 是从 PixelOS 优化拆出的独立 LSPosed 模块，用于配置 Pixel 启动器的最近任务栏和桌面 Dock。

[下载 v1.0.0 APK](https://github.com/leyodr9000/PixelLauncherTools/releases/download/v1.0.0/PixelLauncherTools-v1.0.0.apk) · [查看 Releases](https://github.com/leyodr9000/PixelLauncherTools/releases)

## 功能

- 最近任务栏可调整背景、大小、固定应用上限与「所有应用」按钮的位置。
- 支持应用抽屉展开动画、底边轻滑预览任务栏、平板导航条显示设置。
- 最近任务操作按钮支持随手势淡入，也可隐藏按钮并下移任务卡片。
- 桌面 Dock 搜索框可跟随启动器、移到图标上方或隐藏。

## 安装

适用于 Android 17（API 37）、Pixel 启动器 907，以及支持 libxposed API 102 的 LSPosed 环境。界面调整主要适用于手机竖屏。

1. 安装 APK，在 LSPosed 启用模块，仅勾选 **Pixel 启动器**（`com.google.android.apps.nexuslauncher`）。
2. 如果同时使用 PixelOS 优化，关闭其中的「最近任务栏」，并将其 Dock 搜索框设为「跟随启动器」，以免两个模块同时修改同一项布局。
3. 更改设置后，点击右上角的「重载桌面」。首次启用时，如启动器进程尚未加载模块，重载按钮可通过 Root 停止启动器进程。

## 构建

需要 JDK 17 和 Android SDK `android-37.0`。使用仓库内的 Gradle Wrapper。

```sh
./gradlew assembleRelease
```

Windows 使用 `gradlew.bat assembleRelease`。未签名 APK 位于 `build/outputs/apk/release/`。日常安装请使用 Releases 中的签名 APK。

## 许可证

项目采用 [Apache License 2.0](LICENSE)。来源与改动见 [NOTICE](NOTICE)。
