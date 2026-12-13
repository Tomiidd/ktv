# 星野KTV (WildKTV) iPadOS / iOS 原生版

1:1 复刻安卓版「星野KTV」全部核心功能，专为 **iPad 9（10.2 寸横屏大屏）** 及 iPadOS 16+ 优化：

- **默认直达「离线曲库」**：支持拼音首字母秒搜、默认「按时间排序」与「按名称排序（中文拼音）」切换、删除二次确认（默认取消）。
- **B 站高清搜歌与离线缓存**：支持 B 站扫码登录解锁 **1080P** 超清（游客 720P），`AVAssetExportPresetPassthrough` 无损封装 MP4 + 封面 + 网易云/LRCLIB 同步歌词。
- **3 秒双轨纯伴奏 FFT 毫秒对齐**：全原生 Swift 波形对齐 + `AVMutableComposition` 双音轨 **0ms 瞬切「原唱 / 伴奏」**（无纯伴奏时自动回退 CoreAudio `MTAudioProcessingTap` 实时保留低频消原唱）。
- **锁定习惯对齐**：仅原唱/伴奏两档、默认原唱、默认关歌词、无升降调、切后台自动暂停、常驻右上角扫码点歌二维码 + 接下来 5 首歌预览 + 自适应大字号双行扫光歌词 + YIN 实时评分与战报。
- **手机扫码点歌台（端口 `18899`）**：原生 `Network.framework` HTTP 服务器，直接复用 [wildktv_remote.html](Resources/wildktv_remote.html)。
- **与安卓 / 小米电视曲库互通**：文件保存在 iPad「文件」App → **我的 iPad → 星野KTV → WildKTV/**，支持右上角「导入 WildKTV 曲库」从 U 盘/文件夹一键去重导入。

## 一键云编译并安装到 iPad 9（Windows 电脑）

1. **推送代码到 GitHub 触发免费 macOS 云编译**：
   ```powershell
   cd d:\tableFile\Study\AI\ktv
   git push -u origin main
   ```
2. 打开 `https://github.com/Tomiidd/ktv/actions` → 点最新的 **Build WildKTV iPadOS IPA** → 下载底部产物 **`WildKTV-iPad-ipa`** 并解压得到 `WildKTV-iPad.ipa`。
3. 在 Windows 上打开 **Sideloadly**（https://sideloadly.io/ ）：
   - USB 连接 iPad 9；
   - 拖入 `WildKTV-iPad.ipa`；
   - 填入一个**状态正常的 Apple 账户**，点击 **Start** 自动签名并安装到 iPad 9；
   - 安装后在 iPad 上打开 **设置 → 通用 → VPN 与设备管理** 信任开发者证书即可启动！
   - （提示：首次在 iPadOS 16+ 上运行自签 App 还需在 **设置 → 隐私与安全性 → 开发者模式** 中打开开发者模式并重启一次。）
