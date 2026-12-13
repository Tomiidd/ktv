import SwiftUI

struct HotspotQrView: View {
    @ObservedObject var vm: KtvViewModel

    var body: some View {
        ScrollView {
            HStack(alignment: .top, spacing: 20) {
                // Left: QR Card
                VStack(spacing: 16) {
                    Text("手机扫码点歌台")
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(.white)

                    if let qr = KtvHttpServer.generateQrImage(content: vm.remoteUrl, scale: 10) {
                        Image(uiImage: qr)
                            .interpolation(.none)
                            .resizable()
                            .frame(width: 240, height: 240)
                            .padding(14)
                            .background(Color.white)
                            .clipShape(RoundedRectangle(cornerRadius: 18))
                            .shadow(color: KtvTheme.neonCyan.opacity(0.35), radius: 16)
                    }

                    VStack(spacing: 6) {
                        Text(vm.remoteUrl)
                            .font(.system(size: 16, weight: .bold, design: .monospaced))
                            .foregroundColor(KtvTheme.neonCyan)
                        Text(vm.serverRunning ? "点歌服务器运行中（端口 \(vm.serverPort)）" : "点歌服务器未启动")
                            .font(.system(size: 13))
                            .foregroundColor(vm.serverRunning ? KtvTheme.green : .orange)
                    }

                    Button {
                        vm.refreshHostIps()
                        vm.showToast("已刷新局域网地址：\(vm.remoteUrl)")
                    } label: {
                        Label("刷新局域网地址", systemImage: "arrow.clockwise")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 18)
                            .padding(.vertical, 10)
                            .background(KtvTheme.pinkVioletGradient)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)

                    if vm.hostIps.count > 1 {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("全部可用 IP：")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(KtvTheme.textSecondary)
                            ForEach(vm.hostIps, id: \.self) { ip in
                                Text("http://\(ip):\(vm.serverPort)")
                                    .font(.system(size: 12, design: .monospaced))
                                    .foregroundColor(.white.opacity(0.85))
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(10)
                        .background(KtvTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                    }
                }
                .padding(22)
                .frame(width: 340)
                .background(KtvTheme.surface)
                .overlay(RoundedRectangle(cornerRadius: 18).stroke(KtvTheme.neonCyan.opacity(0.35), lineWidth: 1))
                .clipShape(RoundedRectangle(cornerRadius: 18))

                // Right: Scoring Mode + Setup Guide
                VStack(alignment: .leading, spacing: 16) {
                    // Scoring mode selector
                    VStack(alignment: .leading, spacing: 10) {
                        Text("K 歌实时评分模式")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundColor(.white)

                        ForEach(ScoringMode.allCases) { mode in
                            let selected = vm.scoringMode == mode
                            Button {
                                vm.setScoringMode(mode)
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                                        .foregroundColor(selected ? KtvTheme.neonPink : KtvTheme.textSecondary)
                                        .font(.system(size: 18))
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(mode.label)
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundColor(.white)
                                        Text(mode.desc)
                                            .font(.system(size: 12))
                                            .foregroundColor(KtvTheme.textSecondary)
                                    }
                                    Spacer()
                                }
                                .padding(12)
                                .background(selected ? KtvTheme.neonPink.opacity(0.14) : KtvTheme.surfaceElevated)
                                .overlay(RoundedRectangle(cornerRadius: 12).stroke(selected ? KtvTheme.neonPink : Color.clear, lineWidth: 1))
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(18)
                    .background(KtvTheme.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 16))

                    // Setup & Interop Tips
                    VStack(alignment: .leading, spacing: 10) {
                        Text("使用与曲库互通说明")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundColor(.white)

                        tipRow(icon: "wifi", color: KtvTheme.neonCyan, text: "多人扫码点歌：好友手机连同一 Wi-Fi（或连同一手机热点），微信/浏览器扫码即可选离线歌、联网搜歌缓存、切歌、切换原伴唱并发送大屏弹幕。")
                        tipRow(icon: "hifispeaker.fill", color: KtvTheme.neonPink, text: "iPad 9 音响接法：直接通过 3.5mm AUX 音频线或蓝牙连接户外 K 歌音响，无线话筒直连音响硬件混响，零延迟输出伴奏+双人声。")
                        tipRow(icon: "externaldrive.fill", color: KtvTheme.gold, text: "与安卓/小米电视曲库互通：曲库保存在系统「文件」App → 我的 iPad → 星野KTV → WildKTV/ 目录，可直接和 U 盘里的 WildKTV/ 文件夹互相拷贝（保留视频、纯伴奏、歌词与封面）。")
                    }
                    .padding(18)
                    .background(KtvTheme.surface)
                    .clipShape(RoundedRectangle(cornerRadius: 16))
                }
                .frame(maxWidth: .infinity)
            }
            .padding(20)
        }
    }

    private func tipRow(icon: String, color: Color, text: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Image(systemName: icon)
                .foregroundColor(color)
                .frame(width: 22)
                .padding(.top, 2)
            Text(text)
                .font(.system(size: 13))
                .foregroundColor(KtvTheme.textSecondary)
                .fixedSize(horizontal: false, vertical: true)
        }
    }
}
