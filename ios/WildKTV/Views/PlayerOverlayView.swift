import SwiftUI
import AVFoundation
import UIKit

struct PlayerOverlayView: View {
    @ObservedObject var vm: KtvViewModel
    @State private var showControls = true
    @State private var hideTask: Task<Void, Never>?

    var body: some View {
        GeometryReader { geo in
            ZStack {
                Color.black.ignoresSafeArea()

                // Hardware-accelerated AVPlayerLayer
                AVPlayerLayerView(player: vm.player.player)
                    .ignoresSafeArea()
                    .contentShape(Rectangle())
                    .onTapGesture {
                        withAnimation(.easeInOut(duration: 0.2)) {
                            showControls.toggle()
                        }
                        if showControls { scheduleAutoHide() }
                    }

                // Sleek neon audio stage backdrop for pure audio files (MP3/M4A/FLAC/WAV)
                if LibraryStore.isAudioFile(vm.nowPlaying.activeSong?.localVideoPath) {
                    ZStack {
                        RadialGradient(
                            colors: [Color(hex: 0x2E145E), Color(hex: 0x120C28), Color(hex: 0x070712)],
                            center: .center,
                            startRadius: 20,
                            endRadius: 520
                        )
                        .ignoresSafeArea()

                        VStack(spacing: 12) {
                            ZStack {
                                Circle()
                                    .fill(KtvTheme.pinkVioletGradient)
                                    .frame(width: 96, height: 96)
                                    .overlay(Circle().stroke(Color.white.opacity(0.35), lineWidth: 2))
                                Image(systemName: "music.note")
                                    .font(.system(size: 44, weight: .bold))
                                    .foregroundColor(.white)
                            }
                            Text(vm.nowPlaying.title.isEmpty ? "纯音频播放" : vm.nowPlaying.title)
                                .font(.system(size: 28, weight: .heavy))
                                .foregroundColor(.white)
                                .multilineTextAlignment(.center)
                                .lineLimit(2)
                                .padding(.horizontal, 40)
                            if !vm.nowPlaying.artist.isEmpty {
                                Text(vm.nowPlaying.artist)
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundColor(KtvTheme.neonCyan)
                            }
                            if !vm.nowPlaying.showLyrics {
                                Text("纯音频播放中 · 可在底部控制栏开启同步歌词")
                                    .font(.system(size: 13))
                                    .foregroundColor(KtvTheme.textSecondary)
                            }
                        }
                    }
                    .allowsHitTesting(false)
                }

                // Buffering indicator
                if vm.nowPlaying.isBuffering {
                    ProgressView("正在缓冲视频...")
                        .padding(16)
                        .background(Color.black.opacity(0.65))
                        .foregroundColor(.white)
                        .tint(KtvTheme.neonCyan)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                }

                // Top-left: Back to Song Selector + Now Playing + Upcoming 5 songs HUD + Live Scoring HUD
                VStack(alignment: .leading, spacing: 10) {
                    HStack(alignment: .top) {
                        VStack(alignment: .leading, spacing: 8) {
                            // Back button + Song Title & Vocal Mode pill (aligned with TV top-left HUD)
                            HStack(spacing: 10) {
                                Button {
                                    vm.showPlayerOverlay = false
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "chevron.left")
                                            .font(.system(size: 14, weight: .heavy))
                                        Text("返回")
                                            .font(.system(size: 14, weight: .bold))
                                    }
                                    .foregroundColor(.white)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 9)
                                    .background(KtvTheme.neonPink)
                                    .clipShape(Capsule())
                                    .shadow(color: KtvTheme.neonPink.opacity(0.45), radius: 8)
                                }
                                .buttonStyle(.plain)

                                HStack(spacing: 10) {
                                    Text(vm.nowPlaying.title)
                                        .font(.system(size: 18, weight: .heavy))
                                        .foregroundColor(.white)
                                        .lineLimit(1)
                                    Text(vm.nowPlaying.vocalMode.label)
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(vm.nowPlaying.vocalMode == .original ? .white : Color(hex: 0x08101C))
                                        .padding(.horizontal, 9)
                                        .padding(.vertical, 3)
                                        .background(vm.nowPlaying.vocalMode == .original ? KtvTheme.neonPink : KtvTheme.neonCyan)
                                        .clipShape(Capsule())
                                }
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(Color.black.opacity(0.55))
                                .clipShape(RoundedRectangle(cornerRadius: 12))
                            }

                            // Live Scoring HUD
                            if vm.scoringMode != .off && vm.liveScoring.isActive {
                                LiveScoringHud(state: vm.liveScoring)
                            }

                            // Upcoming 5 songs list
                            let upcoming = vm.upcomingFiveTitles
                            if !upcoming.isEmpty {
                                VStack(alignment: .leading, spacing: 3) {
                                    Text("接下来播放：")
                                        .font(.system(size: 11, weight: .bold))
                                        .foregroundColor(KtvTheme.neonCyan)
                                    ForEach(Array(upcoming.enumerated()), id: \.offset) { idx, item in
                                        Text("\(idx + 1). \(item.title)")
                                            .font(.system(size: 12, weight: .medium))
                                            .foregroundColor(.white.opacity(0.9))
                                            .lineLimit(1)
                                    }
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .background(Color.black.opacity(0.45))
                                .clipShape(RoundedRectangle(cornerRadius: 10))
                                .frame(maxWidth: 260, alignment: .leading)
                            }
                        }

                        Spacer()

                        // Permanent compact top-right QR Code (just like KTV rooms!)
                        if vm.serverRunning, let qr = KtvHttpServer.generateQrImage(content: vm.remoteUrl, scale: 6) {
                            VStack(spacing: 4) {
                                Image(uiImage: qr)
                                    .interpolation(.none)
                                    .resizable()
                                    .frame(width: 82, height: 82)
                                    .padding(5)
                                    .background(Color.white)
                                    .clipShape(RoundedRectangle(cornerRadius: 8))
                                Text("扫码点歌")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundColor(.white)
                            }
                            .padding(6)
                            .background(Color.black.opacity(0.55))
                            .clipShape(RoundedRectangle(cornerRadius: 12))
                        }
                    }
                    .padding(.horizontal, 20)
                    .padding(.top, 16)

                    // Floating Danmaku cheers
                    if !vm.danmakuList.isEmpty {
                        VStack(alignment: .leading, spacing: 6) {
                            ForEach(vm.danmakuList.suffix(4)) { dm in
                                HStack(spacing: 6) {
                                    Text(dm.sender)
                                        .font(.system(size: 12, weight: .bold))
                                        .foregroundColor(Color(hex: dm.colorHex))
                                    Text(dm.text)
                                        .font(.system(size: 14, weight: .heavy))
                                        .foregroundColor(.white)
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 5)
                                .background(Color.black.opacity(0.55))
                                .clipShape(Capsule())
                            }
                        }
                        .padding(.horizontal, 20)
                    }

                    Spacer()

                    // KTV Dual-Line Color-Wipe Lyrics (default OFF, adaptive large font!)
                    if vm.nowPlaying.showLyrics && !vm.nowPlaying.lyrics.isEmpty {
                        KtvDualLineLyricsView(
                            lyrics: vm.nowPlaying.lyrics,
                            positionMs: vm.playbackPositionMs + vm.nowPlaying.lyricsOffsetMs,
                            screenWidth: geo.size.width
                        )
                        .padding(.horizontal, 28)
                        .padding(.bottom, showControls ? 8 : 26)
                    }

                    // Bottom Control Bar (NO key-shift UI!)
                    if showControls {
                        bottomControlBar
                            .transition(.move(edge: .bottom).combined(with: .opacity))
                    }
                }
            }
        }
        .onAppear {
            scheduleAutoHide()
        }
        .onDisappear {
            hideTask?.cancel()
        }
    }

    private var bottomControlBar: some View {
        VStack(spacing: 10) {
            // Seek / Progress row
            HStack(spacing: 12) {
                Text(formatTimeMs(vm.playbackPositionMs))
                    .font(.system(size: 12, weight: .semibold, design: .monospaced))
                    .foregroundColor(.white)
                    .frame(width: 48, alignment: .trailing)

                let maxMs = Double(max(1000, vm.nowPlaying.durationMs))
                Slider(
                    value: Binding(
                        get: { min(maxMs, max(0, Double(vm.playbackPositionMs))) },
                        set: { newVal in
                            vm.seek(toMs: Int64(newVal))
                            scheduleAutoHide()
                        }
                    ),
                    in: 0...maxMs
                )
                .tint(KtvTheme.neonPink)

                Text(formatTimeMs(vm.nowPlaying.durationMs))
                    .font(.system(size: 12, weight: .semibold, design: .monospaced))
                    .foregroundColor(KtvTheme.textSecondary)
                    .frame(width: 48, alignment: .leading)
            }

            // Main Controls Row (Play/Pause, Skip, Replay, Original/Accompaniment, Lyrics, Offset, Scoring)
            HStack(spacing: 10) {
                controlButton(
                    icon: vm.nowPlaying.isPlaying ? "pause.fill" : "play.fill",
                    label: vm.nowPlaying.isPlaying ? "暂停" : "播放",
                    accent: KtvTheme.neonPink
                ) {
                    vm.togglePlayPause()
                    scheduleAutoHide()
                }

                controlButton(
                    icon: "forward.end.fill",
                    label: "切歌",
                    accent: Color.white.opacity(0.16)
                ) {
                    vm.playNextFromQueue(showScoreModalIfEligible: false)
                    scheduleAutoHide()
                }

                controlButton(
                    icon: "arrow.counterclockwise",
                    label: "重唱",
                    accent: Color.white.opacity(0.16)
                ) {
                    vm.replayCurrent()
                    scheduleAutoHide()
                }

                controlButton(
                    icon: "mic.fill",
                    label: vm.nowPlaying.vocalMode == .original ? "原唱 → 切伴奏" : "伴奏 → 切原唱",
                    accent: vm.nowPlaying.vocalMode == .original ? KtvTheme.violet : KtvTheme.neonCyan,
                    darkText: vm.nowPlaying.vocalMode == .accompaniment
                ) {
                    vm.toggleVocalMode()
                    scheduleAutoHide()
                }

                controlButton(
                    icon: "captions.bubble.fill",
                    label: vm.nowPlaying.showLyrics ? "歌词: 开" : "歌词: 关",
                    accent: vm.nowPlaying.showLyrics ? KtvTheme.gold : Color.white.opacity(0.16),
                    darkText: vm.nowPlaying.showLyrics
                ) {
                    vm.toggleLyrics()
                    scheduleAutoHide()
                }

                if vm.nowPlaying.showLyrics {
                    Button {
                        vm.adjustLyricsOffset(-500)
                        scheduleAutoHide()
                    } label: {
                        Text("-0.5s")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 9)
                            .background(Color.white.opacity(0.16))
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)

                    Button {
                        vm.adjustLyricsOffset(500)
                        scheduleAutoHide()
                    } label: {
                        Text("+0.5s")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundColor(.white)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 9)
                            .background(Color.white.opacity(0.16))
                            .clipShape(RoundedRectangle(cornerRadius: 10))
                    }
                    .buttonStyle(.plain)
                }

                Spacer(minLength: 0)

                // Quick Scoring Toggle
                Button {
                    let next: ScoringMode = (vm.scoringMode == .off) ? .ambientMic : .off
                    vm.setScoringMode(next)
                    scheduleAutoHide()
                } label: {
                    Label(vm.scoringMode == .off ? "评分关" : "评分开", systemImage: "waveform.path.ecg")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundColor(vm.scoringMode == .off ? KtvTheme.textSecondary : KtvTheme.green)
                        .padding(.horizontal, 10)
                        .padding(.vertical, 9)
                        .background(Color.white.opacity(0.12))
                        .clipShape(RoundedRectangle(cornerRadius: 10))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 14)
        .background(
            LinearGradient(
                colors: [Color.black.opacity(0.0), Color.black.opacity(0.82)],
                startPoint: .top,
                endPoint: .bottom
            )
        )
    }

    private func controlButton(
        icon: String,
        label: String,
        accent: Color,
        darkText: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: icon)
                    .font(.system(size: 13, weight: .bold))
                Text(label)
                    .font(.system(size: 13, weight: .bold))
            }
            .foregroundColor(darkText ? Color(hex: 0x08101C) : .white)
            .padding(.horizontal, 13)
            .padding(.vertical, 9)
            .background(accent)
            .clipShape(RoundedRectangle(cornerRadius: 10))
        }
        .buttonStyle(.plain)
    }

    private func scheduleAutoHide() {
        hideTask?.cancel()
        hideTask = Task {
            try? await Task.sleep(nanoseconds: 6_500_000_000)
            if !Task.isCancelled {
                withAnimation(.easeInOut(duration: 0.25)) {
                    showControls = false
                }
            }
        }
    }
}

// MARK: - Live Scoring HUD

private struct LiveScoringHud: View {
    let state: LiveScoringState

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text("实时评分")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundColor(KtvTheme.textSecondary)
                Text("\(state.currentScore)")
                    .font(.system(size: 24, weight: .black, design: .rounded))
                    .foregroundColor(KtvTheme.gold)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) {
                    Text("音高 \(state.detectedNote)")
                        .font(.system(size: 12, weight: .bold, design: .monospaced))
                        .foregroundColor(KtvTheme.neonCyan)
                    if state.combo > 1 {
                        Text("\(state.combo) COMBO")
                            .font(.system(size: 11, weight: .black))
                            .foregroundColor(KtvTheme.neonPink)
                    }
                    if !state.lastRating.isEmpty {
                        Text(state.lastRating)
                            .font(.system(size: 11, weight: .black))
                            .foregroundColor(KtvTheme.gold)
                    }
                }
                // Live pitch bar
                GeometryReader { g in
                    ZStack(alignment: .leading) {
                        Capsule().fill(Color.white.opacity(0.18))
                        Capsule()
                            .fill(KtvTheme.cyanBlueGradient)
                            .frame(width: max(6, g.size.width * CGFloat(state.vocalLevel)))
                        Circle()
                            .fill(KtvTheme.gold)
                            .frame(width: 8, height: 8)
                            .offset(x: g.size.width * CGFloat(state.pitchAccuracy) - 4)
                    }
                }
                .frame(width: 150, height: 8)
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(Color.black.opacity(0.55))
        .clipShape(RoundedRectangle(cornerRadius: 12))
    }
}

// MARK: - KTV Dual-Line Alternating Color-Wipe Lyrics

private struct KtvDualLineLyricsView: View {
    let lyrics: [LyricLine]
    let positionMs: Int64
    let screenWidth: CGFloat

    var body: some View {
        let activeIdx = LyricsParser.findActiveLineIndex(lyrics: lyrics, positionMs: positionMs)
        let currentIdx = max(0, activeIdx)
        let topIdx = (currentIdx % 2 == 0) ? currentIdx : (currentIdx + 1 < lyrics.count ? currentIdx + 1 : currentIdx)
        let bottomIdx = (currentIdx % 2 == 1) ? currentIdx : (currentIdx + 1 < lyrics.count ? currentIdx + 1 : -1)
        let fontSize = min(40, max(26, screenWidth * 0.036))

        VStack(spacing: 10) {
            if topIdx >= 0 && topIdx < lyrics.count {
                let line = lyrics[topIdx]
                let isCurrent = (topIdx == activeIdx)
                let progress: CGFloat = isCurrent ? LyricsParser.lineProgress(line: line, positionMs: positionMs) : 0
                HStack {
                    wipeText(line.text, progress: progress, isCurrent: isCurrent, fontSize: fontSize)
                    Spacer()
                }
            }
            if bottomIdx >= 0 && bottomIdx < lyrics.count {
                let line = lyrics[bottomIdx]
                let isCurrent = (bottomIdx == activeIdx)
                let progress: CGFloat = isCurrent ? LyricsParser.lineProgress(line: line, positionMs: positionMs) : 0
                HStack {
                    Spacer()
                    wipeText(line.text, progress: progress, isCurrent: isCurrent, fontSize: fontSize)
                }
            }
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 12)
        .background(Color.black.opacity(0.42))
        .clipShape(RoundedRectangle(cornerRadius: 16))
    }

    private func wipeText(_ text: String, progress: CGFloat, isCurrent: Bool, fontSize: CGFloat) -> some View {
        Text(text)
            .font(.system(size: fontSize, weight: .heavy))
            .foregroundColor(Color.white.opacity(isCurrent ? 0.92 : 0.65))
            .shadow(color: .black.opacity(0.9), radius: 4, x: 1, y: 2)
            .overlay(
                GeometryReader { g in
                    Text(text)
                        .font(.system(size: fontSize, weight: .heavy))
                        .foregroundColor(KtvTheme.neonCyan)
                        .shadow(color: KtvTheme.neonCyan.opacity(0.6), radius: 6)
                        .frame(width: g.size.width, alignment: .leading)
                        .mask(
                            HStack(spacing: 0) {
                                Rectangle()
                                    .frame(width: g.size.width * progress)
                                Spacer(minLength: 0)
                            }
                        )
                }
            )
            .lineLimit(1)
            .minimumScaleFactor(0.65)
    }
}

// MARK: - AVPlayerLayer UIViewRepresentable

private struct AVPlayerLayerView: UIViewRepresentable {
    let player: AVPlayer

    func makeUIView(context: Context) -> PlayerContainerView {
        let view = PlayerContainerView()
        view.playerLayer.player = player
        view.playerLayer.videoGravity = .resizeAspect
        view.backgroundColor = .black
        return view
    }

    func updateUIView(_ uiView: PlayerContainerView, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
    }

    final class PlayerContainerView: UIView {
        override static var layerClass: AnyClass { AVPlayerLayer.self }
        var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
    }
}
