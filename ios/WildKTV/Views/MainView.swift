import SwiftUI
import UniformTypeIdentifiers

private enum FolderPickerMode {
    case mountUsb
    case importToLocal
}

struct MainView: View {
    @ObservedObject var vm: KtvViewModel
    @State private var showFolderImporter = false
    @State private var folderPickerMode: FolderPickerMode = .mountUsb

    private let tabs: [(title: String, icon: String)] = [
        ("离线曲库", "music.note.house.fill"),
        ("联网搜歌", "magnifyingglass"),
        ("已点队列", "list.bullet.rectangle.portrait"),
        ("扫码/设置", "qrcode")
    ]

    private func openUsbMountPicker() {
        folderPickerMode = .mountUsb
        showFolderImporter = true
    }

    private func openLocalImportPicker() {
        folderPickerMode = .importToLocal
        showFolderImporter = true
    }

    var body: some View {
        ZStack {
            KtvTheme.bgDeep.ignoresSafeArea()

            HStack(spacing: 0) {
                sidebar
                Divider().background(KtvTheme.borderSubtle)
                VStack(spacing: 0) {
                    topBar
                    contentArea
                }
            }

            if vm.showPlayerOverlay && !vm.nowPlaying.songId.isEmpty {
                PlayerOverlayView(vm: vm)
                    .environment(\.colorScheme, .dark)
                    .transition(.opacity)
                    .zIndex(20)
            }

            if let summary = vm.scoreSummary {
                ScoreCelebrationModal(summary: summary) {
                    vm.scoreSummary = nil
                }
                .transition(.scale.combined(with: .opacity))
                .zIndex(30)
            }

            if vm.showBiliLoginModal {
                BiliLoginModal(vm: vm)
                    .transition(.opacity)
                    .zIndex(35)
            }

            if let toast = vm.toastMessage {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(KtvTheme.onCyanText)
                        .padding(.horizontal, 22)
                        .padding(.vertical, 11)
                        .background(KtvTheme.neonCyan)
                        .clipShape(Capsule())
                        .shadow(color: KtvTheme.neonCyan.opacity(0.45), radius: 14)
                        .padding(.bottom, 28)
                }
                .allowsHitTesting(false)
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .zIndex(50)
            }
        }
        .animation(.easeInOut(duration: 0.2), value: vm.showPlayerOverlay)
        .animation(.easeInOut(duration: 0.2), value: vm.toastMessage)
        .fileImporter(
            isPresented: $showFolderImporter,
            allowedContentTypes: [.folder],
            allowsMultipleSelection: false
        ) { result in
            if case .success(let urls) = result, let folder = urls.first {
                switch folderPickerMode {
                case .mountUsb:
                    vm.mountUsbFolder(folder)
                case .importToLocal:
                    vm.importExternalFolder(folder)
                }
            }
        }
    }

    private var sidebar: some View {
        VStack(spacing: 14) {
            VStack(spacing: 6) {
                Image(systemName: "mic.fill")
                    .font(.system(size: 28, weight: .bold))
                    .foregroundStyle(KtvTheme.pinkVioletGradient)
                Text("星野KTV")
                    .font(.system(size: 20, weight: .heavy))
                    .foregroundStyle(KtvTheme.pinkVioletGradient)
                Text("iPad 便携点歌台")
                    .font(.system(size: 11, weight: .medium))
                    .foregroundColor(KtvTheme.textSecondary)
            }
            .padding(.top, 20)
            .padding(.bottom, 8)

            ForEach(0..<tabs.count, id: \.self) { idx in
                let isSelected = vm.selectedTab == idx
                Button {
                    vm.selectedTab = idx
                    if idx == 3 { vm.refreshHostIps() }
                } label: {
                    HStack(spacing: 10) {
                        Image(systemName: tabs[idx].icon)
                            .font(.system(size: 18, weight: .semibold))
                            .frame(width: 24)
                        Text(tabs[idx].title)
                            .font(.system(size: 15, weight: isSelected ? .bold : .medium))
                        Spacer()
                        if idx == 0 && !vm.songs.isEmpty {
                            Text("\(vm.songs.count)")
                                .font(.system(size: 12, weight: .bold))
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(isSelected ? Color.white.opacity(0.25) : KtvTheme.surfaceElevated)
                                .clipShape(Capsule())
                        } else if idx == 2 && !vm.queue.isEmpty {
                            Text("\(vm.queue.count)")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 2)
                                .background(KtvTheme.neonPink.opacity(0.9))
                                .clipShape(Capsule())
                        }
                    }
                    .foregroundColor(isSelected ? .white : KtvTheme.textSecondary)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 13)
                    .background(
                        RoundedRectangle(cornerRadius: 12)
                            .fill(isSelected ? AnyShapeStyle(KtvTheme.pinkVioletGradient) : AnyShapeStyle(Color.clear))
                    )
                }
                .buttonStyle(.plain)
            }

            Spacer()

            // Return to fullscreen player button when singing
            if !vm.nowPlaying.songId.isEmpty {
                Button {
                    vm.showPlayerOverlay = true
                } label: {
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 6) {
                            Image(systemName: vm.nowPlaying.isPlaying ? "waveform" : "pause.circle.fill")
                                .foregroundColor(KtvTheme.neonCyan)
                            Text("正在演唱")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(KtvTheme.neonCyan)
                        }
                        Text(vm.nowPlaying.title)
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundColor(KtvTheme.textPrimary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(12)
                    .background(KtvTheme.surfaceElevated)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(KtvTheme.neonCyan.opacity(0.5), lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
            }

            // Active downloads pill
            let activeDownloads = vm.downloads.values.filter { !$0.isFailed }
            if let dl = activeDownloads.first {
                VStack(alignment: .leading, spacing: 4) {
                    Text("下载中(\(activeDownloads.count)): \(dl.title)")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(KtvTheme.gold)
                        .lineLimit(1)
                    ProgressView(value: Double(dl.progress))
                        .tint(KtvTheme.gold)
                }
                .padding(10)
                .background(KtvTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 10))
            }

            // Network & cache footer
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 6) {
                    Circle()
                        .fill(vm.isOnline ? KtvTheme.green : KtvTheme.gold)
                        .frame(width: 8, height: 8)
                    Text(vm.isOnline ? "已联网 · 可搜歌缓存" : "离线畅唱模式")
                        .font(.system(size: 11, weight: .medium))
                        .foregroundColor(KtvTheme.textSecondary)
                }
                if vm.activeUsb != nil {
                    Text("U盘 \(vm.usbSongCount) 首 · 本机 \(vm.localSongCount) 首")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundColor(KtvTheme.neonCyan)
                } else {
                    Text("已缓存 \(vm.songs.count) 首 · \(formatFileSize(vm.totalCacheBytes))")
                        .font(.system(size: 11))
                        .foregroundColor(KtvTheme.textSecondary.opacity(0.8))
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.bottom, 14)
        }
        .padding(.horizontal, 12)
        .frame(width: 196)
        .background(KtvTheme.surface)
    }

    private var topBar: some View {
        HStack(spacing: 12) {
            Text(tabs[vm.selectedTab].title)
                .font(.system(size: 20, weight: .bold))
                .foregroundColor(KtvTheme.textPrimary)

            Spacer()

            // USB direct-mount button (zero-copy playback & cross-device WildKTV/)
            Button {
                openUsbMountPicker()
            } label: {
                if vm.isScanningUsb {
                    Label("扫描 U 盘中...", systemImage: "externaldrive.fill")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(KtvTheme.neonCyan)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(KtvTheme.surfaceElevated)
                        .clipShape(Capsule())
                } else if vm.activeUsb != nil {
                    Label("U盘已连（\(vm.usbSongCount)首）", systemImage: "externaldrive.fill.badge.checkmark")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(KtvTheme.onCyanText)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(KtvTheme.neonCyan)
                        .clipShape(Capsule())
                } else {
                    Label("连接 U 盘", systemImage: "externaldrive.badge.plus")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(KtvTheme.neonCyan)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(KtvTheme.surfaceElevated)
                        .overlay(Capsule().stroke(KtvTheme.neonCyan.opacity(0.45), lineWidth: 1))
                        .clipShape(Capsule())
                }
            }
            .buttonStyle(.plain)
            .disabled(vm.isScanningUsb)

            // Bilibili 1080P Login button
            Button {
                if vm.biliAccount.isLoggedIn {
                    vm.showBiliLoginModal = true
                } else {
                    vm.openBiliLoginModal()
                }
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: vm.biliAccount.isLoggedIn ? "checkmark.seal.fill" : "tv.fill")
                    Text(vm.biliAccount.isLoggedIn ? "B站: \(vm.biliAccount.uname) (1080P)" : "B站扫码解锁1080P")
                }
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(vm.biliAccount.isLoggedIn ? KtvTheme.green : KtvTheme.gold)
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(KtvTheme.surfaceElevated)
                .clipShape(Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 12)
        .background(KtvTheme.surface.opacity(0.8))
    }

    @ViewBuilder
    private var contentArea: some View {
        switch vm.selectedTab {
        case 0:
            LocalLibraryView(vm: vm, onConnectUsb: openUsbMountPicker)
        case 1:
            OnlineSearchView(vm: vm)
        case 2:
            QueueAndHistoryView(vm: vm)
        default:
            HotspotQrView(
                vm: vm,
                onConnectUsb: openUsbMountPicker,
                onImportFolder: openLocalImportPicker
            )
        }
    }
}

// MARK: - Bilibili QR Login Modal

private struct BiliLoginModal: View {
    @ObservedObject var vm: KtvViewModel

    var body: some View {
        ZStack {
            Color.black.opacity(0.72).ignoresSafeArea()
                .onTapGesture { vm.closeBiliLoginModal() }

            VStack(spacing: 16) {
                HStack {
                    Text(vm.biliAccount.isLoggedIn ? "B 站账号状态" : "B 站扫码登录（解锁 1080P 超清）")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)
                    Spacer()
                    Button {
                        vm.closeBiliLoginModal()
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 24))
                            .foregroundColor(KtvTheme.textSecondary)
                    }
                    .buttonStyle(.plain)
                }

                if vm.biliAccount.isLoggedIn {
                    VStack(spacing: 12) {
                        Image(systemName: "checkmark.seal.fill")
                            .font(.system(size: 48))
                            .foregroundColor(KtvTheme.green)
                        Text("已登录：\(vm.biliAccount.uname)")
                            .font(.system(size: 18, weight: .bold))
                            .foregroundColor(KtvTheme.textPrimary)
                        Text("后续缓存 MV 将自动优先拉取 1080P 高清画质")
                            .font(.system(size: 14))
                            .foregroundColor(KtvTheme.textSecondary)

                        HStack(spacing: 14) {
                            Button("退出登录") {
                                vm.logoutBili()
                                vm.closeBiliLoginModal()
                            }
                            .padding(.horizontal, 20)
                            .padding(.vertical, 10)
                            .background(Color.red.opacity(0.25))
                            .foregroundColor(.red)
                            .clipShape(RoundedRectangle(cornerRadius: 10))

                            Button("关闭") {
                                vm.closeBiliLoginModal()
                            }
                            .padding(.horizontal, 24)
                            .padding(.vertical, 10)
                            .background(KtvTheme.pinkVioletGradient)
                            .foregroundColor(.white)
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .padding(.top, 8)
                    }
                    .padding(.vertical, 16)
                } else {
                    if let url = vm.biliQrUrl, let img = KtvHttpServer.generateQrImage(content: url, scale: 8) {
                        Image(uiImage: img)
                            .interpolation(.none)
                            .resizable()
                            .frame(width: 220, height: 220)
                            .padding(12)
                            .background(Color.white)
                            .clipShape(RoundedRectangle(cornerRadius: 16))
                    } else {
                        ProgressView()
                            .tint(KtvTheme.neonCyan)
                            .frame(width: 220, height: 220)
                    }

                    Text(vm.biliQrStatus)
                        .font(.system(size: 14, weight: .medium))
                        .foregroundColor(KtvTheme.neonCyan)
                        .multilineTextAlignment(.center)

                    Button("刷新二维码") {
                        vm.refreshBiliLoginQr()
                    }
                    .padding(.horizontal, 20)
                    .padding(.vertical, 10)
                    .background(KtvTheme.surfaceElevated)
                    .foregroundColor(KtvTheme.textPrimary)
                    .clipShape(RoundedRectangle(cornerRadius: 10))
                }
            }
            .padding(24)
            .frame(width: 420)
            .background(KtvTheme.surface)
            .overlay(RoundedRectangle(cornerRadius: 20).stroke(KtvTheme.neonPink.opacity(0.35), lineWidth: 1))
            .clipShape(RoundedRectangle(cornerRadius: 20))
        }
    }
}

// MARK: - End-of-Song Celebration Score Modal

private struct ScoreCelebrationModal: View {
    let summary: ScoreSummary
    let onDismiss: () -> Void

    var rankColor: Color {
        switch summary.rank {
        case "SSS", "SS": return KtvTheme.gold
        case "S": return KtvTheme.neonPink
        case "A": return KtvTheme.neonCyan
        default: return KtvTheme.green
        }
    }

    var body: some View {
        ZStack {
            Color.black.opacity(0.75).ignoresSafeArea()
            VStack(spacing: 16) {
                Text("演唱评分战报")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundColor(KtvTheme.textSecondary)

                Text(summary.songTitle)
                    .font(.system(size: 22, weight: .heavy))
                    .foregroundColor(KtvTheme.textPrimary)
                    .lineLimit(1)

                HStack(alignment: .lastTextBaseline, spacing: 18) {
                    Text(summary.rank)
                        .font(.system(size: 64, weight: .black))
                        .foregroundColor(rankColor)
                    Text("\(summary.totalScore) 分")
                        .font(.system(size: 40, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)
                }

                Text(summary.comment)
                    .font(.system(size: 16, weight: .semibold))
                    .foregroundColor(KtvTheme.neonCyan)

                HStack(spacing: 16) {
                    metricChip(title: "音准", value: "\(summary.pitchScore)")
                    metricChip(title: "节奏", value: "\(summary.rhythmScore)")
                    metricChip(title: "稳定", value: "\(summary.stabilityScore)")
                    metricChip(title: "最高连击", value: "\(summary.maxCombo)x")
                }

                Button(action: onDismiss) {
                    Text("继续开唱")
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(.white)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 12)
                        .background(KtvTheme.pinkVioletGradient)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .padding(.top, 6)
            }
            .padding(28)
            .frame(width: 440)
            .background(KtvTheme.surface)
            .overlay(RoundedRectangle(cornerRadius: 22).stroke(rankColor.opacity(0.6), lineWidth: 1.5))
            .clipShape(RoundedRectangle(cornerRadius: 22))
        }
    }

    private func metricChip(title: String, value: String) -> some View {
        VStack(spacing: 4) {
            Text(value)
                .font(.system(size: 18, weight: .bold))
                .foregroundColor(KtvTheme.textPrimary)
            Text(title)
                .font(.system(size: 12))
                .foregroundColor(KtvTheme.textSecondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 10)
        .background(KtvTheme.surfaceElevated)
        .clipShape(RoundedRectangle(cornerRadius: 10))
    }
}
