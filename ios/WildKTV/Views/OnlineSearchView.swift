import SwiftUI

struct OnlineSearchView: View {
    @ObservedObject var vm: KtvViewModel

    private let hotQueries = [
        "周杰伦 晴天", "陈奕迅 十年", "邓紫棋 泡沫", "林俊杰 江南",
        "凤凰传奇 奢香夫人", "刀郎 罗刹海市", "王菲 红豆", "五月天 突然好想你",
        "薛之谦 演员", "张学友 吻别"
    ]

    private let columns = [
        GridItem(.flexible(), spacing: 14),
        GridItem(.flexible(), spacing: 14)
    ]

    var body: some View {
        VStack(spacing: 12) {
            // Search input + button
            HStack(spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(KtvTheme.textSecondary)
                    TextField("输入歌名或歌手（如：晴天 周杰伦）", text: $vm.onlineKeyword)
                        .foregroundColor(KtvTheme.textPrimary)
                        .submitLabel(.search)
                        .onSubmit { vm.searchOnline() }
                    if !vm.onlineKeyword.isEmpty {
                        Button {
                            vm.onlineKeyword = ""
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
                    vm.searchOnline()
                } label: {
                    Text(vm.isSearching ? "搜索中..." : "全网搜歌")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 20)
                        .padding(.vertical, 11)
                        .background(KtvTheme.pinkVioletGradient)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }
                .buttonStyle(.plain)
                .disabled(vm.isSearching)
            }
            .padding(.horizontal, 20)
            .padding(.top, 12)

            // Search category pills
            HStack(spacing: 10) {
                ForEach(SearchCategory.allCases) { cat in
                    let active = vm.searchCategory == cat
                    Button {
                        vm.searchCategory = cat
                        if !vm.onlineKeyword.trimmingCharacters(in: .whitespaces).isEmpty {
                            vm.searchOnline(category: cat)
                        }
                    } label: {
                        Text(cat.label)
                            .font(.system(size: 13, weight: active ? .bold : .medium))
                            .foregroundColor(active ? KtvTheme.onCyanText : KtvTheme.textSecondary)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 7)
                            .background(active ? KtvTheme.neonCyan : KtvTheme.surfaceElevated)
                            .clipShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
                Spacer()

                Button {
                    if vm.activeUsb != nil {
                        vm.setStorageTarget(vm.storageTarget == .usb ? .internalStorage : .usb)
                    } else {
                        vm.selectedTab = 3
                        vm.showToast("请先在「扫码/设置」里连接 exFAT 格式 U 盘")
                    }
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: (vm.storageTarget == .usb && vm.activeUsb != nil) ? "externaldrive.fill" : "ipad")
                        Text((vm.storageTarget == .usb && vm.activeUsb != nil) ? "缓存至：U盘" : "缓存至：本机")
                    }
                    .font(.system(size: 12, weight: .bold))
                    .foregroundColor((vm.storageTarget == .usb && vm.activeUsb != nil) ? KtvTheme.onCyanText : KtvTheme.textSecondary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 7)
                    .background((vm.storageTarget == .usb && vm.activeUsb != nil) ? KtvTheme.neonCyan : KtvTheme.surfaceElevated)
                    .clipShape(Capsule())
                }
                .buttonStyle(.plain)
            }
            .padding(.horizontal, 20)

            // Hot search chips
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    Text("热门金曲：")
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundColor(KtvTheme.textSecondary)
                    ForEach(hotQueries, id: \.self) { q in
                        Button {
                            vm.searchOnline(keyword: q)
                        } label: {
                            Text(q)
                                .font(.system(size: 12, weight: .medium))
                                .foregroundColor(KtvTheme.textPrimary)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 6)
                                .background(KtvTheme.surface)
                                .overlay(Capsule().stroke(KtvTheme.borderSubtle, lineWidth: 1))
                                .clipShape(Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.horizontal, 20)
            }

            if vm.isSearching {
                Spacer()
                ProgressView("正在搜索高清 KTV MV 资源...")
                    .tint(KtvTheme.neonCyan)
                    .foregroundColor(KtvTheme.textSecondary)
                Spacer()
            } else if let err = vm.searchError, vm.searchResults.isEmpty {
                Spacer()
                Text(err)
                    .font(.system(size: 15))
                    .foregroundColor(KtvTheme.textSecondary)
                Spacer()
            } else if vm.searchResults.isEmpty {
                Spacer()
                VStack(spacing: 10) {
                    Image(systemName: "sparkles.tv")
                        .font(.system(size: 48))
                        .foregroundColor(KtvTheme.neonPink.opacity(0.6))
                    Text("输入歌名或点上方热门金曲开始搜歌")
                        .font(.system(size: 16, weight: .semibold))
                        .foregroundColor(KtvTheme.textPrimary)
                    Text("联网即可无损缓存 1080P/720P MV + 封面 + 同步歌词，断网也能离线畅唱")
                        .font(.system(size: 13))
                        .foregroundColor(KtvTheme.textSecondary)
                }
                Spacer()
            } else {
                let cachedIds = vm.downloadedIds
                ScrollView {
                    LazyVGrid(columns: columns, spacing: 14) {
                        ForEach(vm.searchResults) { track in
                            OnlineTrackCard(
                                track: track,
                                isDownloaded: cachedIds.contains(track.id),
                                downloadState: vm.downloads[track.id],
                                onCache: { vm.downloadTrack(track) },
                                onQueueAndCache: { vm.enqueueOnlineTrack(track, orderedBy: "主机点歌", autoDownload: true) },
                                onPlayDirect: { vm.playOnlineTrackDirect(track) }
                            )
                        }
                    }
                    .padding(.horizontal, 20)

                    if vm.hasMoreSearch {
                        Button {
                            vm.searchOnline(loadMore: true)
                        } label: {
                            Text(vm.isLoadingMore ? "正在加载更多..." : "加载更多结果")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(KtvTheme.neonCyan)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 12)
                                .background(KtvTheme.surfaceElevated)
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                        .buttonStyle(.plain)
                        .disabled(vm.isLoadingMore)
                        .padding(.horizontal, 20)
                        .padding(.top, 12)
                    }
                    Spacer(minLength: 24)
                }
            }
        }
    }
}

private struct OnlineTrackCard: View {
    let track: OnlineTrack
    let isDownloaded: Bool
    let downloadState: DownloadTaskState?
    let onCache: () -> Void
    let onQueueAndCache: () -> Void
    let onPlayDirect: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 12) {
                AsyncImage(url: URL(string: track.coverUrl)) { phase in
                    switch phase {
                    case .success(let image):
                        image.resizable().scaledToFill()
                    default:
                        ZStack {
                            KtvTheme.surfaceElevated
                            Image(systemName: "play.tv")
                                .foregroundColor(KtvTheme.textSecondary)
                        }
                    }
                }
                .frame(width: 92, height: 60)
                .clipShape(RoundedRectangle(cornerRadius: 10))

                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        if track.isKtvLikely {
                            Text("KTV")
                                .font(.system(size: 10, weight: .black))
                                .foregroundColor(.white)
                                .padding(.horizontal, 5)
                                .padding(.vertical, 2)
                                .background(KtvTheme.neonPink)
                                .clipShape(RoundedRectangle(cornerRadius: 4))
                        }
                        Text(track.cleanTitle)
                            .font(.system(size: 15, weight: .bold))
                            .foregroundColor(KtvTheme.textPrimary)
                            .lineLimit(1)
                    }
                    Text(track.title)
                        .font(.system(size: 12))
                        .foregroundColor(KtvTheme.textSecondary)
                        .lineLimit(1)

                    HStack(spacing: 8) {
                        Text(track.artist)
                            .font(.system(size: 12))
                            .foregroundColor(KtvTheme.textSecondary.opacity(0.9))
                            .lineLimit(1)
                        Text(formatDuration(track.durationSec))
                            .font(.system(size: 12, design: .monospaced))
                            .foregroundColor(KtvTheme.neonCyan)
                        if !track.playCountText.isEmpty {
                            Text(track.playCountText)
                                .font(.system(size: 11))
                                .foregroundColor(KtvTheme.textSecondary.opacity(0.7))
                        }
                    }
                }
                Spacer(minLength: 0)
            }

            if let dl = downloadState {
                VStack(alignment: .leading, spacing: 4) {
                    HStack {
                        Text(dl.statusText)
                            .font(.system(size: 12, weight: .medium))
                            .foregroundColor(dl.isFailed ? .red : KtvTheme.gold)
                            .lineLimit(1)
                        Spacer()
                        if dl.totalMb > 0 && !dl.isFailed {
                            Text(String(format: "%.1f / %.1f MB", dl.downloadedMb, dl.totalMb))
                                .font(.system(size: 11, design: .monospaced))
                                .foregroundColor(KtvTheme.textSecondary)
                        }
                    }
                    if !dl.isFailed {
                        ProgressView(value: Double(dl.progress))
                            .tint(KtvTheme.gold)
                    }
                }
            }

            HStack(spacing: 8) {
                Button(action: onPlayDirect) {
                    Label("立即唱", systemImage: "play.fill")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(KtvTheme.pinkVioletGradient)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                Button(action: onQueueAndCache) {
                    Label("点歌", systemImage: "plus")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(.white)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(KtvTheme.violet)
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                }
                .buttonStyle(.plain)

                if isDownloaded {
                    Label("已缓存", systemImage: "checkmark.circle.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(KtvTheme.green)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 7)
                        .background(KtvTheme.green.opacity(0.18))
                        .clipShape(RoundedRectangle(cornerRadius: 8))
                } else {
                    Button(action: onCache) {
                        Label(downloadState?.isFailed == true ? "重试缓存" : "缓存离线", systemImage: "arrow.down.circle.fill")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 11)
                            .padding(.vertical, 7)
                            .background(Color(hex: 0x0284C7))
                            .clipShape(RoundedRectangle(cornerRadius: 8))
                    }
                    .buttonStyle(.plain)
                    .disabled(downloadState != nil && downloadState?.isFailed == false)
                }

                Spacer(minLength: 0)
            }
        }
        .padding(12)
        .background(KtvTheme.surface)
        .overlay(RoundedRectangle(cornerRadius: 14).stroke(KtvTheme.borderSubtle, lineWidth: 1))
        .clipShape(RoundedRectangle(cornerRadius: 14))
    }
}
