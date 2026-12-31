import SwiftUI

struct QueueAndHistoryView: View {
    @ObservedObject var vm: KtvViewModel

    var body: some View {
        HStack(spacing: 18) {
            // Left: Ordered Queue + Decoupled Offline Shuffle-Loop
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Text("已点歌单 (\(vm.queue.count))")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)

                    Spacer()

                    // Single merged Offline Shuffle-Loop toggle (hidden shuffle bag, never pollutes user queue!)
                    Button {
                        vm.toggleOfflineShuffleLoop()
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "shuffle")
                            Text(vm.isLoopEnabled ? "离线随机循环: 开" : "离线随机循环")
                        }
                        .font(.system(size: 13, weight: .bold))
                        .foregroundColor(vm.isLoopEnabled ? KtvTheme.onCyanText : KtvTheme.neonCyan)
                        .padding(.horizontal, 12)
                        .padding(.vertical, 8)
                        .background(vm.isLoopEnabled ? KtvTheme.neonCyan : KtvTheme.surfaceElevated)
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)

                    if !vm.queue.isEmpty {
                        Button {
                            vm.playNextFromQueue(showScoreModalIfEligible: false)
                        } label: {
                            Label(vm.nowPlaying.songId.isEmpty ? "开始播放" : "切下一首", systemImage: "play.fill")
                                .font(.system(size: 13, weight: .bold))
                                .foregroundColor(.white)
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(KtvTheme.pinkVioletGradient)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)

                        Button {
                            vm.clearQueue()
                        } label: {
                            Text("清空")
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(.red.opacity(0.9))
                                .padding(.horizontal, 10)
                                .padding(.vertical, 8)
                                .background(Color.red.opacity(0.14))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                        }
                        .buttonStyle(.plain)
                    }
                }

                if vm.queue.isEmpty {
                    Spacer()
                    VStack(spacing: 10) {
                        Image(systemName: vm.isLoopEnabled ? "shuffle.circle.fill" : "music.note.list")
                            .font(.system(size: 44))
                            .foregroundColor(vm.isLoopEnabled ? KtvTheme.neonCyan : KtvTheme.textSecondary.opacity(0.5))
                        Text(vm.isLoopEnabled ? "离线随机循环运行中" : "当前点歌队列为空")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(KtvTheme.textPrimary)
                        Text(vm.isLoopEnabled ? "你或好友随时点的新歌都会自动优先插播，播完后再无缝继续随机循环" : "去离线曲库、联网搜歌或微信扫码点几首歌吧")
                            .font(.system(size: 13))
                            .foregroundColor(KtvTheme.textSecondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(24)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 10) {
                            ForEach(Array(vm.queue.enumerated()), id: \.element.id) { idx, item in
                                HStack(spacing: 12) {
                                    Text("\(idx + 1)")
                                        .font(.system(size: 15, weight: .black, design: .monospaced))
                                        .foregroundColor(idx == 0 ? KtvTheme.neonPink : KtvTheme.textSecondary)
                                        .frame(width: 28)

                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(item.title)
                                            .font(.system(size: 15, weight: .bold))
                                            .foregroundColor(KtvTheme.textPrimary)
                                            .lineLimit(1)
                                        Text("\(item.artist) · \(item.orderedBy)")
                                            .font(.system(size: 12))
                                            .foregroundColor(KtvTheme.textSecondary)
                                            .lineLimit(1)
                                    }

                                    Spacer()

                                    if idx > 0 {
                                        Button {
                                            vm.pinQueueItem(item.queueId)
                                        } label: {
                                            Text("顶歌")
                                                .font(.system(size: 12, weight: .semibold))
                                                .foregroundColor(KtvTheme.neonCyan)
                                                .padding(.horizontal, 10)
                                                .padding(.vertical, 6)
                                                .background(KtvTheme.neonCyan.opacity(0.14))
                                                .clipShape(RoundedRectangle(cornerRadius: 8))
                                        }
                                        .buttonStyle(.plain)
                                    }

                                    Button {
                                        vm.removeQueueItem(item.queueId)
                                    } label: {
                                        Image(systemName: "xmark")
                                            .font(.system(size: 12, weight: .bold))
                                            .foregroundColor(KtvTheme.textSecondary)
                                            .padding(8)
                                            .background(KtvTheme.surfaceElevated)
                                            .clipShape(RoundedRectangle(cornerRadius: 8))
                                    }
                                    .buttonStyle(.plain)
                                }
                                .padding(12)
                                .background(KtvTheme.surface)
                                .overlay(RoundedRectangle(cornerRadius: 12).stroke(KtvTheme.borderSubtle, lineWidth: 1))
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                            }
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity)
            .padding(16)
            .background(KtvTheme.surface.opacity(0.5))
            .clipShape(RoundedRectangle(cornerRadius: 16))

            // Right: Outdoor Singer High Score Leaderboard
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Image(systemName: "trophy.fill")
                        .foregroundColor(KtvTheme.gold)
                    Text("歌神高分榜")
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(KtvTheme.textPrimary)
                    Spacer()
                }

                if vm.scores.isEmpty {
                    Spacer()
                    VStack(spacing: 8) {
                        Image(systemName: "star.circle")
                            .font(.system(size: 40))
                            .foregroundColor(KtvTheme.gold.opacity(0.5))
                        Text("还没有评分记录")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(KtvTheme.textPrimary)
                        Text("唱完一首歌后会自动生成 SSS / SS / S 战报并上榜")
                            .font(.system(size: 12))
                            .foregroundColor(KtvTheme.textSecondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    Spacer()
                } else {
                    ScrollView {
                        LazyVStack(spacing: 8) {
                            ForEach(Array(vm.scores.prefix(30).enumerated()), id: \.element.id) { idx, rec in
                                HStack(spacing: 10) {
                                    Text("#\(idx + 1)")
                                        .font(.system(size: 14, weight: .black, design: .monospaced))
                                        .foregroundColor(idx < 3 ? KtvTheme.gold : KtvTheme.textSecondary)
                                        .frame(width: 34)

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(rec.songTitle)
                                            .font(.system(size: 14, weight: .bold))
                                            .foregroundColor(KtvTheme.textPrimary)
                                            .lineLimit(1)
                                        Text("音准\(rec.pitchScore) · 节奏\(rec.rhythmScore) · \(rec.scoringMode)")
                                            .font(.system(size: 11))
                                            .foregroundColor(KtvTheme.textSecondary)
                                            .lineLimit(1)
                                    }

                                    Spacer()

                                    VStack(alignment: .trailing, spacing: 1) {
                                        Text("\(rec.score)")
                                            .font(.system(size: 18, weight: .black))
                                            .foregroundColor(KtvTheme.neonCyan)
                                        Text(rec.rank)
                                            .font(.system(size: 11, weight: .black))
                                            .foregroundColor(KtvTheme.gold)
                                    }
                                }
                                .padding(10)
                                .background(KtvTheme.surface)
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                        }
                    }
                }
            }
            .frame(width: 320)
            .padding(16)
            .background(KtvTheme.surface.opacity(0.5))
            .clipShape(RoundedRectangle(cornerRadius: 16))
        }
        .padding(20)
    }
}
