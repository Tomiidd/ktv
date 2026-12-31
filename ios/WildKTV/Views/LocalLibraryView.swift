import SwiftUI
import UIKit

struct LocalLibraryView: View {
    @ObservedObject var vm: KtvViewModel
    let onConnectUsb: () -> Void
    @State private var songPendingDelete: SongItem? = nil

    private let columns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    private var summaryTitle: String {
        if vm.usbSongCount > 0 {
            return "离线曲库共 \(vm.songs.count) 首（含 U 盘 \(vm.usbSongCount) 首，即插即唱）"
        }
        return "离线已缓存 \(vm.songs.count) 首"
    }

    var body: some View {
        VStack(spacing: 14) {
            // Search & Sort Header
            HStack(spacing: 12) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(KtvTheme.textSecondary)
                    TextField("搜本地歌名 / 歌手 / 拼音首字母（如 ZJL、QT）", text: $vm.localFilter)
                        .foregroundColor(KtvTheme.textPrimary)
                        .autocorrectionDisabled()
                    if !vm.localFilter.isEmpty {
                        Button {
                            vm.localFilter = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(KtvTheme.textSecondary)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
                .background(KtvTheme.surfaceElevated)
                .clipShape(RoundedRectangle(cornerRadius: 12))

                Button {
                    vm.toggleSortOrder()
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: vm.sortOrder == .byTime ? "clock.arrow.circlepath" : "textformat.abc")
                        Text(vm.sortOrder.label)
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(KtvTheme.neonCyan)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                    .background(KtvTheme.surfaceElevated)
                    .overlay(RoundedRectangle(cornerRadius: 12).stroke(KtvTheme.neonCyan.opacity(0.35), lineWidth: 1))
                    .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)

                Button {
                    vm.refreshLocalLibrary()
                    vm.showToast("已刷新本地曲库（\(vm.songs.count) 首）")
                } label: {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(KtvTheme.textPrimary)
                        .padding(11)
                        .background(KtvTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)
            .padding(.top, 14)

            // TV-aligned USB & local library summary strip
            HStack(spacing: 10) {
                Text(summaryTitle)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(KtvTheme.textSecondary)
                    .lineLimit(1)

                Spacer()

                if let usb = vm.activeUsb {
                    Button {
                        vm.refreshUsbMount(announce: true)
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: "externaldrive.fill")
                            Text("U盘(\(usb.name)) · 剩 \(formatFileSize(usb.freeBytes))")
                        }
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(KtvTheme.neonCyan)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(KtvTheme.neonCyan.opacity(0.14))
                        .overlay(Capsule().stroke(KtvTheme.neonCyan.opacity(0.45), lineWidth: 1))
                        .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                } else {
                    Button(action: onConnectUsb) {
                        HStack(spacing: 5) {
                            Image(systemName: "externaldrive.badge.plus")
                            Text("插 U 盘直接唱")
                        }
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(KtvTheme.neonCyan)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(KtvTheme.surfaceElevated)
                        .overlay(Capsule().stroke(KtvTheme.neonCyan.opacity(0.35), lineWidth: 1))
                        .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }

                Text("本机：\(formatFileSize(vm.totalCacheBytes))")
                    .font(.system(size: 12))
                    .foregroundColor(KtvTheme.textSecondary.opacity(0.85))
            }
            .padding(.horizontal, 20)

            let list = vm.filteredLocalSongs
            if list.isEmpty {
                Spacer()
                VStack(spacing: 14) {
                    Image(systemName: "music.note.list")
                        .font(.system(size: 52))
                        .foregroundColor(KtvTheme.textSecondary.opacity(0.5))
                    Text(vm.songs.isEmpty ? "离线曲库还是空的" : "没有找到匹配的歌曲")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)
                    Text(vm.songs.isEmpty ? "去「联网搜歌」下载 MV，或插入 exFAT 格式 U 盘点「连接 U 盘」不占空间直接唱（与小米电视互通）" : "换个歌名、歌手或拼音首字母试试")
                        .font(.system(size: 14))
                        .foregroundColor(KtvTheme.textSecondary)
                        .multilineTextAlignment(.center)
                    if vm.songs.isEmpty {
                        HStack(spacing: 12) {
                            Button(action: onConnectUsb) {
                                Label("连接 U 盘直接唱", systemImage: "externaldrive.badge.plus")
                                    .font(.system(size: 15, weight: .bold))
                                    .foregroundColor(KtvTheme.onCyanText)
                                    .padding(.horizontal, 22)
                                    .padding(.vertical, 11)
                                    .background(KtvTheme.neonCyan)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)

                            Button {
                                vm.selectedTab = 1
                            } label: {
                                Text("去联网搜歌缓存")
                                    .font(.system(size: 15, weight: .bold))
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 22)
                                    .padding(.vertical, 11)
                                    .background(KtvTheme.pinkVioletGradient)
                                    .clipShape(Capsule())
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
                .padding(32)
                Spacer()
            } else {
                ScrollView {
                    LazyVGrid(columns: columns, spacing: 14) {
                        ForEach(list) { song in
                            LocalSongCard(
                                song: song,
                                isPlayingNow: vm.nowPlaying.songId == song.id,
                                matchState: vm.backingMatches[song.id],
                                onPlay: { vm.playLocalSong(song) },
                                onEnqueue: { vm.enqueueLocalSong(song) },
                                onMatchBacking: { vm.matchPureBacking(for: song) },
                                onDelete: { songPendingDelete = song }
                            )
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.bottom, 24)
                }
            }
        }
        .alert(
            "确认删除歌曲？",
            isPresented: Binding(
                get: { songPendingDelete != nil },
                set: { if !$0 { songPendingDelete = nil } }
            ),
            presenting: songPendingDelete
        ) { song in
            Button("取消", role: .cancel) {
                songPendingDelete = nil
            }
            Button("删除", role: .destructive) {
                vm.deleteSong(song)
                songPendingDelete = nil
            }
        } message: { song in
            if song.isUsbStorage {
                Text("确定要从外接 U 盘删除「\(song.title)」吗？将同时清理 U 盘上对应的视频与伴奏文件。")
            } else {
                Text("确定要从本机曲库删除「\(song.title)」吗？将同时清理对应视频与伴奏缓存。")
            }
        }
    }
}

private struct LocalSongCard: View {
    let song: SongItem
    let isPlayingNow: Bool
    let matchState: BackingMatchState?
    let onPlay: () -> Void
    let onEnqueue: () -> Void
    let onMatchBacking: () -> Void
    let onDelete: () -> Void

    private var audioExtLabel: String? {
        guard let path = song.localVideoPath, LibraryStore.isAudioFile(path) else { return nil }
        let ext = URL(fileURLWithPath: path).pathExtension.uppercased()
        return ext.isEmpty ? nil : ext
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                ZStack(alignment: .bottomTrailing) {
                    coverThumbnail
                        .frame(width: 84, height: 58)
                        .clipShape(RoundedRectangle(cornerRadius: 10))

                    Text(song.isUsbStorage ? "U盘" : "离线")
                        .font(.system(size: 10, weight: .heavy))
                        .foregroundColor(song.isUsbStorage ? KtvTheme.onCyanText : .white)
                        .padding(.horizontal, 5)
                        .padding(.vertical, 2)
                        .background(song.isUsbStorage ? KtvTheme.neonCyan : KtvTheme.green.opacity(0.9))
                        .clipShape(RoundedRectangle(cornerRadius: 5))
                        .padding(3)
                }

                VStack(alignment: .leading, spacing: 4) {
                    Text(song.title)
                        .font(.system(size: 16, weight: .bold))
                        .foregroundColor(isPlayingNow ? KtvTheme.neonCyan : KtvTheme.textPrimary)
                        .lineLimit(1)

                    HStack(spacing: 8) {
                        Text(song.artist)
                            .font(.system(size: 13))
                            .foregroundColor(KtvTheme.textSecondary)
                            .lineLimit(1)
                        if let ext = audioExtLabel {
                            Text(ext)
                                .font(.system(size: 11, weight: .bold))
                                .foregroundColor(KtvTheme.gold)
                        }
                        if song.durationSec > 0 {
                            Text(formatDuration(song.durationSec))
                                .font(.system(size: 12, design: .monospaced))
                                .foregroundColor(KtvTheme.textSecondary.opacity(0.8))
                        }
                        Text(formatFileSize(song.fileSizeBytes))
                            .font(.system(size: 11))
                            .foregroundColor(KtvTheme.textSecondary.opacity(0.7))
                    }
                }
                Spacer(minLength: 0)
            }

            if let ms = matchState {
                VStack(alignment: .leading, spacing: 4) {
                    Text(ms.statusText)
                        .font(.system(size: 12, weight: .medium))
                        .foregroundColor(ms.isFailed ? .orange : KtvTheme.neonCyan)
                        .lineLimit(1)
                    if !ms.isFailed {
                        ProgressView(value: Double(ms.progress))
                            .tint(KtvTheme.neonCyan)
                    }
                }
            }

            // Simplified action row aligned with Android: 立即唱 · +点歌 · 删除
            HStack(spacing: 8) {
                Button(action: onPlay) {
                    Label(isPlayingNow ? "演唱中" : "立即唱", systemImage: "play.fill")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(KtvTheme.pinkVioletGradient)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                Button(action: onEnqueue) {
                    Label("点歌", systemImage: "plus")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(KtvTheme.violet)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                Button(action: onDelete) {
                    Text("删除")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(Color(hex: 0x7F1D1D))
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                Spacer(minLength: 0)
            }
        }
        .padding(12)
        .background(KtvTheme.surface)
        .overlay(
            RoundedRectangle(cornerRadius: 14)
                .stroke(isPlayingNow ? KtvTheme.neonCyan : KtvTheme.borderSubtle, lineWidth: isPlayingNow ? 1.5 : 1)
        )
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }

    @ViewBuilder
    private var coverThumbnail: some View {
        if let path = song.localCoverPath, let uiImg = UIImage(contentsOfFile: path) {
            Image(uiImage: uiImg)
                .resizable()
                .scaledToFill()
        } else if let url = URL(string: song.coverUrl), !song.coverUrl.isEmpty {
            AsyncImage(url: url) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().scaledToFill()
                default:
                    placeholderCover
                }
            }
        } else {
            placeholderCover
        }
    }

    private var placeholderCover: some View {
        ZStack {
            KtvTheme.surfaceElevated
            Image(systemName: "music.note")
                .font(.system(size: 22))
                .foregroundColor(KtvTheme.neonPink.opacity(0.75))
        }
    }
}
