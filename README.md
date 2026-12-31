# 电视直播 TV

一个面向 Android TV 的 CCTV 直播应用：内置 GeckoView（Firefox 同款浏览器引擎）加载 CCTV 官方直播页，由官方播放器负责视频解密；外层提供原生频道列表和遥控器切台。

## 为什么用 GeckoView

CCTV 的 `cdrm` / `udrm` 直播流中，**AAC 音频是明文，H.264 视频数据是加扰的**。普通 ExoPlayer/标准 HLS 只能解出音频，视频会花屏；官网播放器需要现代浏览器环境（WebAssembly + MSE）来解密和播放。

实测设备 Mi Box 4 是 **Android 6.0.1 + 系统 WebView 56.0.2924.87**，这个 WebView 没有默认开启 WebAssembly，官网会直接提示“浏览器不支持视频播放”。设备上的 Firefox 143 可以正常播放，因此 App 内置 **GeckoView 143**，使用和 Firefox 相同的引擎，同时保留原生频道列表和遥控器交互。

## 功能

- 20 个 CCTV 频道（CCTV-1 ~ 17、5+、CCTV-4 美洲/欧洲）
- 原生频道列表，遥控器上下切台，OK 播放/暂停
- GeckoView 全屏加载官方页面，注入 CSS/JS 隐藏网页头部、右侧节目单和分享栏
- 频道列表显示时 GeckoView 缩到右侧，避免视频层遮挡原生控件
- 页面加载失败/内核崩溃时显示原生提示
- 自动允许网页音频自动播放

## 构建

通过 GitHub Actions 构建，不需要本机安装 Android SDK。

1. 把仓库推到 GitHub。
2. 打开 **Actions → Build Android TV APK → Run workflow**（或 push 到 `main` / `feat/**`）。
3. 构建完成后下载 artifact：`tv-live-debug-apk`。
4. 解压得到 `app-debug.apk`。

工作流使用 JDK 17、Android SDK 35、Gradle 8.9、AGP 8.7.3、Kotlin 2.2.10。GeckoView 依赖体积较大（AAR 约 300MB），首次构建会比较慢；APK 只打包 `armeabi-v7a`，大小约 80MB。

## 安装到电视

在电视/盒子上开启开发者模式和 ADB 调试，然后：

```bash
adb connect <电视IP>:5555
adb install -r app-debug.apk
```

如果覆盖安装提示签名不一致，先卸载旧版：

```bash
adb uninstall com.liuping.tvlivetv
adb install app-debug.apk
```

## 操作

| 按键 | 功能 |
|---|---|
| 上 / 下 | 切换频道 |
| OK / 确认 | 播放 / 暂停；错误状态下重试 |
| 左 | 呼出频道列表 |
| 右 / 返回 | 返回播放器 |
| 返回（播放器状态） | 退出应用 |

## 已知限制

- APK 体积较大（GeckoView 引擎），首次启动比原生播放器慢。
- 依赖 CCTV 官网页面结构；页面 DOM 调整可能导致全屏注入失效，需要更新注入脚本。
- 未实现 EPG、回看/时移、收藏和远程控制。
- 非官方客户端，仅适合个人自用；请勿公开分发 APK 或二次转播。

## License

GPL-3.0，见 `LICENSE`。GeckoView 使用 MPL-2.0。
