import SwiftUI

struct HotspotQrView: View {
    @ObservedObject var vm: KtvViewModel
    let onConnectUsb: () -> Void
    let onImportFolder: () -> Void

    var body: some View {
        ScrollView {
            HStack(alignment: .top, spacing: 20) {
                // Left: QR Card
                VStack(spacing: 16) {
                    Text("手机扫码点歌台")
                        .font(.system(size: 20, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)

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
                                    .foregroundColor(KtvTheme.textPrimary.opacity(0.88))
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

                // Right: Theme Skin + USB Storage Card + Scoring Mode + Setup Guide
                VStack(alignment: .leading, spacing: 16) {
                    // Theme Skin Switch (Dark / Light)
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            Label("界面皮肤（黑/白主题）", systemImage: vm.isLightTheme ? "sun.max.fill" : "moon.stars.fill")
                                .font(.system(size: 17, weight: .bold))
                                .foregroundColor(KtvTheme.textPrimary)
                            Spacer()
                            Text(vm.isLightTheme ? "当前：清爽白" : "当前：暗夜黑")
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(KtvTheme.textSecondary)
                        }

                        HStack(spacing: 10) {
                            Button {
                                vm.setLightTheme(false)
                            } label: {
                                Label("暗夜黑皮肤", systemImage: "moon.stars.fill")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundColor(!vm.isLightTheme ? .white : KtvTheme.textSecondary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10)
                                            .fill(!vm.isLightTheme ? AnyShapeStyle(KtvTheme.pinkVioletGradient) : AnyShapeStyle(KtvTheme.surfaceElevated))
                                    )
                            }
                            .buttonStyle(.plain)

                            Button {
                                vm.setLightTheme(true)
                            } label: {
                                Label("清爽白皮肤", systemImage: "sun.max.fill")
                                    .font(.system(size: 14, weight: .bold))
                                    .foregroundColor(vm.isLightTheme ? KtvTheme.onCyanText : KtvTheme.textSecondary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10)
                                            .fill(vm.isLightTheme ? AnyShapeStyle(KtvTheme.neonCyan) : AnyShapeStyle(KtvTheme.surfaceElevated))
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(18)
                    .background(KtvTheme.surface)
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(KtvTheme.borderSubtle, lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 16))

                    // TV-aligned USB Expansion & Storage Settings Card
                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            Label("U 盘扩容曲库与存储设置", systemImage: "externaldrive.fill")
                                .font(.system(size: 17, weight: .bold))
                                .foregroundColor(KtvTheme.textPrimary)
                            Spacer()
                            if vm.activeUsb != nil {
                                Text("已连接 · 即插即唱")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundColor(KtvTheme.onCyanText)
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 4)
                                    .background(KtvTheme.neonCyan)
                                    .clipShape(Capsule())
                            }
                        }

                        if let usb = vm.activeUsb {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("当前 U 盘：\(usb.name)（扫描到 \(vm.usbSongCount) 首曲目）")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(KtvTheme.neonCyan)
                                Text("剩余空间：\(formatFileSize(usb.freeBytes)) / 总容量：\(formatFileSize(usb.totalBytes)) · 互通目录：WildKTV/")
                                    .font(.system(size: 12))
                                    .foregroundColor(KtvTheme.textSecondary)
                            }
                            .padding(10)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .background(KtvTheme.surfaceElevated)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                        } else {
                            Text("未挂载外接 U 盘。将 U 盘插到 iPad 扩展坞后点下方「连接 U 盘」，选中 U 盘根目录即可直接点播里面的所有 MP4/MP3 与 WildKTV 曲库（不占 iPad 空间）。")
                                .font(.system(size: 13))
                                .foregroundColor(KtvTheme.textSecondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }

                        HStack(spacing: 10) {
                            Button(action: onConnectUsb) {
                                Label(vm.activeUsb == nil ? "连接 U 盘" : "更换 U 盘目录", systemImage: "externaldrive.badge.plus")
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundColor(KtvTheme.onCyanText)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 9)
                                    .background(KtvTheme.neonCyan)
                                    .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                            .disabled(vm.isScanningUsb)

                            Button {
                                vm.refreshUsbMount(announce: true)
                            } label: {
                                Label(vm.isScanningUsb ? "扫描中..." : "重新扫描", systemImage: "arrow.clockwise")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(KtvTheme.textPrimary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 9)
                                    .background(KtvTheme.surfaceElevated)
                                    .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                            .disabled(vm.isScanningUsb)

                            if vm.activeUsb != nil {
                                Button {
                                    vm.disconnectUsb()
                                } label: {
                                    Text("断开 U 盘")
                                        .font(.system(size: 13, weight: .semibold))
                                        .foregroundColor(.orange)
                                        .padding(.horizontal, 12)
                                        .padding(.vertical, 9)
                                        .background(Color.orange.opacity(0.15))
                                        .clipShape(RoundedRectangle(cornerRadius: 10))
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        // Storage target toggle
                        HStack(spacing: 10) {
                            Text("新歌下载位置：")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(KtvTheme.textSecondary)

                            ForEach(StorageTarget.allCases) { target in
                                Button {
                                    vm.setStorageTarget(target)
                                } label: {
                                    Text(target == .usb ? "存 U 盘 (WildKTV)" : "存 iPad 本机")
                                        .font(.system(size: 13, weight: .bold))
                                        .foregroundColor(vm.storageTarget == target ? .white : KtvTheme.textSecondary)
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 7)
                                        .background(
                                            RoundedRectangle(cornerRadius: 8)
                                                .fill(vm.storageTarget == target ? AnyShapeStyle(KtvTheme.pinkVioletGradient) : AnyShapeStyle(KtvTheme.surfaceElevated))
                                        )
                                }
                                .buttonStyle(.plain)
                            }
                        }

                        // Migration & Local Copy Import row
                        HStack(spacing: 10) {
                            Button {
                                vm.migrateLocalSongsToUsb()
                            } label: {
                                Label(
                                    vm.isMigratingToUsb ? "迁移中..." : "一键迁移本机(\(vm.localSongCount)首)到 U 盘",
                                    systemImage: "arrow.right.doc.on.clipboard"
                                )
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 13)
                                .padding(.vertical, 8)
                                .background(KtvTheme.violet)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                            .disabled(vm.isMigratingToUsb || vm.activeUsb == nil || vm.localSongCount == 0)
                            .opacity((vm.isMigratingToUsb || vm.activeUsb == nil || vm.localSongCount == 0) ? 0.5 : 1.0)

                            Button(action: onImportFolder) {
                                Label(vm.isImportingFolder ? "拷贝中..." : "拷贝导入到本机", systemImage: "folder.badge.plus")
                                    .font(.system(size: 13, weight: .semibold))
                                    .foregroundColor(KtvTheme.textSecondary)
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 8)
                                    .background(KtvTheme.surfaceElevated)
                                    .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                            .buttonStyle(.plain)
                            .disabled(vm.isImportingFolder)
                        }

                        if !vm.migrationStatus.isEmpty {
                            Text(vm.migrationStatus)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(KtvTheme.gold)
                        }
                    }
                    .padding(18)
                    .background(KtvTheme.surface)
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(KtvTheme.neonCyan.opacity(0.28), lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 16))

                    // Scoring mode selector
                    VStack(alignment: .leading, spacing: 10) {
                        Text("K 歌实时评分模式")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundColor(KtvTheme.textPrimary)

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
                                            .foregroundColor(KtvTheme.textPrimary)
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
                    .overlay(RoundedRectangle(cornerRadius: 16).stroke(KtvTheme.borderSubtle, lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 16))

                    // Setup & Interop Tips
                    VStack(alignment: .leading, spacing: 10) {
                        Text("使用与曲库互通说明")
                            .font(.system(size: 17, weight: .bold))
                            .foregroundColor(KtvTheme.textPrimary)

                        tipRow(icon: "wifi", color: KtvTheme.neonCyan, text: "多人扫码点歌：好友手机连同一 Wi-Fi（或连同一手机热点），微信/浏览器扫码即可选离线歌、联网搜歌缓存、切歌、切换原伴唱并发送大屏弹幕。")
                        tipRow(icon: "hifispeaker.fill", color: KtvTheme.neonPink, text: "iPad 9 音响接法：直接通过 3.5mm AUX 音频线或蓝牙连接户外 K 歌音响，无线话筒直连音响硬件混响，零延迟输出伴奏+双人声。")
                        tipRow(icon: "externaldrive.fill", color: KtvTheme.gold, text: "iPad + 小米电视 + 电脑通用 U 盘格式：强烈建议格式化为 exFAT（支持大于 4GB 文件且多端原生读写；NTFS 在 iPad 上仅只读）。视频推荐标准 H.264 MP4/MOV，音频推荐 MP3/M4A/FLAC/WAV；星野 KTV 下载到 WildKTV/ 的歌曲在 iPad 与小米电视上插拔即用。")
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
