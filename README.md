# 电视直播 TV

一个面向 Android TV 的 CCTV 直播应用：全屏加载 CCTV 官方直播页，由官方播放器负责视频解密，外层提供原生频道列表和遥控器切台。

## 为什么用 WebView

CCTV 的 `cdrm` / `udrm` 直播流中，**AAC 音频是明文，H.264 视频数据是加扰的**。普通 ExoPlayer/标准 HLS 播放器只能解出音频，视频会花屏；官网自己也在代码里明确：遇到 `cdrm` 地址时，普通 `<video>` 不支持，必须使用其定制 WASM 播放器。

因此本应用不再尝试原生硬解视频，而是复用官方播放器的解密能力：

- WebView 全屏加载 `https://tv.cctv.com/live/<channel>/`
- 注入 CSS/JS 隐藏网页头部、右侧节目单、分享栏等，只保留播放器并铺满屏幕
- 保留原生频道列表、遥控器切台和状态提示

## 功能

- 20 个 CCTV 频道（CCTV-1 ~ 17、5+、CCTV-4 美洲/欧洲）
- 遥控器上下键切台，OK 播放/暂停，左键频道列表
- 频道列表显示时 WebView 自动缩到右侧，避免视频层遮挡原生控件
- 网页加载失败时显示原生重试提示
- 4 秒后自动隐藏频道列表

## 构建

通过 GitHub Actions 构建，不需要本机安装 Android SDK。

1. 把仓库推到 GitHub。
2. 打开 **Actions → Build Android TV APK → Run workflow**（或 push 到 `main` / `feat/**`）。
3. 构建完成后下载 artifact：`tv-live-debug-apk`。
4. 解压得到 `app-debug.apk`。

工作流使用 JDK 17、Android SDK 35、Gradle 8.9、AGP 8.7.3。

## 安装到电视

在电视/盒子上开启开发者模式和 ADB 调试，然后：

```bash
adb connect <电视IP>:5555
adb install -r app-debug.apk
```

也可以把 APK 拷到 U 盘，用电视文件管理器安装。

## 操作

| 按键 | 功能 |
|---|---|
| 上 / 下 | 切换频道 |
| OK / 确认 | 播放 / 暂停；错误状态下重试 |
| 左 | 呼出频道列表 |
| 右 / 返回 | 返回播放器 |
| 返回（播放器状态） | 退出应用 |

## 已知限制

- 依赖电视系统 WebView 的版本和能力；WebView 过旧可能无法运行官方播放器。
- 页面加载和切台比原生 ExoPlayer 慢。
- CCTV 官网 DOM 调整可能导致全屏 CSS 失效，需要同步更新注入脚本。
- 未实现 EPG、回看/时移、收藏和远程控制。
- 非官方客户端，仅适合个人自用；请勿公开分发 APK 或二次转播。

## License

GPL-3.0，见 `LICENSE`。
