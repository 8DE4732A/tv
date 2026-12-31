# 电视直播 TV

一个面向 Android TV 的原生直播应用：直接调用 CCTV VDN 调度接口获取 HLS 流，用 Media3 ExoPlayer 播放，支持遥控器切台。

当前版本是 MVP：**直播 + 切台**，暂不包含 EPG 节目单、回看/时移和远程控制。

## 功能

- 20 个 CCTV 频道（CCTV-1 ~ 17、5+、CCTV-4 美洲/欧洲）
- 遥控器上下键切台，OK 播放/暂停，左键进入频道列表
- VDN 主/备调度域名自动回退
- 主/备 CDN 线路自动切换
- 播放失败自动重试（最多 3 次）
- 频道当前时段不可播时展示官方提示

## 构建

本仓库通过 GitHub Actions 构建，不需要本机安装 Android SDK。

1. 把仓库推到 GitHub。
2. 打开 **Actions → Build Android TV APK → Run workflow**（或直接 push 到 `main`）。
3. 构建完成后下载 artifact：`tv-live-debug-apk`。
4. 解压得到 `app-debug.apk`。

工作流使用 JDK 17、Android SDK 35、Gradle 8.9、AGP 8.7.3。

## 安装到电视

在电视/盒子上开启开发者模式和 ADB 调试，然后：

```bash
adb connect <电视IP>:5555
adb install -r app-debug.apk
```

如果电视没有 ADB，也可以把 APK 拷到 U 盘，用电视的文件管理器安装。

## 操作

| 按键 | 功能 |
|---|---|
| 上 / 下 | 切换频道 |
| OK / 确认 | 播放 / 暂停；错误状态下重试 |
| 左 | 进入频道列表 |
| 右 | 从频道列表返回播放器 |
| 返回 | 在频道列表时返回播放器；在播放器时退出 |

## 实现说明

```
MainActivity
  ├─ ChannelRepository  静态频道表
  ├─ VdnClient          签名 + 请求 VDN + 解析 manifest/backup
  ├─ ExoPlayer (Media3) HLS 播放
  └─ ChannelAdapter     左侧频道列表
```

取流流程：

1. 生成 `auth-key`：
   `ts-rand-md5(channel + ts + rand + salt).lowercase()`。
2. 请求：
   `https://vdnx.live.cntv.cn/api/v3/vdn/live?channel=<id>&vn=1&pdrm=1&uid=&hbss=<ts>`。
3. 从 `manifest.hls_cdrm` 或 `manifest.hls_nd` 取主地址，`backup` 取备用地址。
4. 交给 ExoPlayer 播放 HLS（H.264/AAC，TS 分片）。

## 已知限制

- 这是非官方客户端，仅适合个人自用；请勿公开分发 APK 或二次转播。
- 频道可用性、清晰度受 CCTV 服务端版权/播出安排控制；部分时段会返回不可播提示。
- 未登录最高 720p；1080p（HSD）需要登录态，当前未实现。
- VDN 的签名 salt 可能随官网播放器更新而变化，届时需要同步修改 `VdnClient`。
- 当前只做直播；回看/时移需要额外的 EPG 和 `starttime` 逻辑。

## License

GPL-3.0，见 `LICENSE`。
