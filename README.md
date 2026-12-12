# 星野KTV (WildKTV) — 开源户外/客厅 KTV 点歌机

把任意安卓手机、平板或小米电视改造成一台**零收费、无广告、支持离线缓存、外接 U 盘扩容曲库、以及 3 秒极速双源波形对齐纯伴奏切换**的便携式 KTV 点歌机，搭配外接 K 歌音响与双无线话筒，客厅或户外随时开唱！

## 核心特性

1. **横屏 KTV 专业点歌台 + 电视遥控器适配**
   - 沉浸式全屏横屏暗黑霓虹控制台，兼容手机/平板触控与 **Android TV / 小米电视遥控器**（支持电视桌面图标 `LEANBACK_LAUNCHER` 与全局金色高亮焦点框）。
   - 支持**拼音首字母快搜**（如输入 `ZJL`、`CYX` 秒搜本地歌曲）、热门歌手/金曲一键搜歌。
   - 播放页遥控器交互：按任意方向键唤出控制栏并自动定位到「原唱/纯伴奏」，左右选择「歌词开关 / 暂停 / 切歌 / 重唱」，按返回键退回点歌台。
2. **外接 U 盘扩容曲库（插上即用，跨设备共享）**
   - 自动监听 U 盘热插拔，仅扫描根目录 `WildKTV/` 文件夹，兼容 App 自包含曲库（`.mp4` + `_backing.wav` + `.lrc` + `.jpg` + `.meta.json`）及手动拷入的 KTV 视频。
   - 支持在「扫码/设置」中手动切换下载目标（**存本机 / 存 U 盘**），并提供**一键迁移本机歌曲到 U 盘（自动去重 + 智能补全伴奏/歌词）**。
3. **3 秒极速双源纯伴奏 + 真·双音轨「原唱 / 纯伴奏」秒切**
   - 零 AI 模型依赖、全安卓架构通用（含 32 位 `armeabi-v7a` 电视与 64 位 `arm64-v8a` 手机）：[BackingTrackMatcher.kt](app/src/main/java/com/wildktv/app/audio/BackingTrackMatcher.kt) + [AudioAligner.kt](app/src/main/java/com/wildktv/app/audio/AudioAligner.kt) 自动拉取 ~3MB 纯伴奏音频流，并通过 FFT 鼓点/低频互相关实现 ±1ms 自动前奏对齐。
   - 通过 Media3 `MergingMediaSource` 与 `TrackSelectionOverride` 实现 **「原唱 ↔ 纯伴奏」零延迟双轨无缝切换**（默认原唱、默认关闭叠加歌词，随时一键切换）。
   - 支持同步 LRC / 逐字 YRC 双行交替扫光歌词、手动「搜词」一键绑定与 ±0.5s 偏移微调。
4. **实时 KTV 评分系统**
   - **户外收音评分模式**：免接线，使用麦克风自适应降噪 + YIN 基频音高与节奏评分；
   - **内录精准评分模式**：对接音响 3.5mm 直播/内录口（LIVE/REC OUT），高精度音准曲线实时打分；
   - 演唱结束自动弹出 **SSS/SS/S/A/B/C 评级欢呼卡片**，并记录至本地「户外歌神高分榜」。
5. **局域网 / 热点多人扫码点歌**
   - 内置轻量级 HTTP 点歌服务器（端口 `8899`）与二维码生成器。
   - 手机连同一 Wi-Fi 或本机热点后微信/浏览器扫码，即可点离线/U盘歌、联网搜歌缓存、置顶/切歌、切原伴唱，并向大屏发送**实时喝彩弹幕**。

## 音响推荐接法

```text
手机 / 小米电视 (运行星野KTV + 可选外接 U 盘 WildKTV/)
   │  蓝牙 / 3.5mm AUX / 电视光纤或音频输出（传伴奏/MV声音）
   ▼
K 歌音响 / 功放 ◄── 2 支 UHF/2.4G 无线话筒（直连音响硬件混响，零延迟）
   │
   └── 喇叭同时混合输出：伴奏 + 双人声
```

## 编译与安装

```powershell
# 运行单元测试
gradle :app:testDebugUnitTest

# 编译 Debug APK
gradle :app:assembleDebug

# 通过 ADB 安装到手机或电视
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
