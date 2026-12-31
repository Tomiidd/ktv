package com.wildktv.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildktv.app.data.MigrationState
import com.wildktv.app.data.OplusOtgState
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.StorageTarget
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.network.BiliAccountInfo
import com.wildktv.app.network.BiliQrSession
import com.wildktv.app.ui.theme.*

@Composable
fun HotspotQrPane(
    isServerRunning: Boolean,
    hostUrls: List<String>,
    isLightTheme: Boolean,
    scoringMode: ScoringMode,
    hasMicPermission: Boolean,
    storageTarget: StorageTarget,
    hasStoragePermission: Boolean,
    activeUsbVolume: UsbVolumeInfo?,
    oplusOtgState: OplusOtgState = OplusOtgState(),
    usbSongCount: Int,
    localSongCount: Int,
    migrationState: MigrationState?,
    biliAccount: BiliAccountInfo,
    biliQrSession: BiliQrSession?,
    biliQrStatus: String,
    generateQr: (String) -> Bitmap?,
    onToggleServer: () -> Unit,
    onRefreshIp: () -> Unit,
    onSelectLightTheme: (Boolean) -> Unit,
    onSelectScoringMode: (ScoringMode) -> Unit,
    onRequestMicPermission: () -> Unit,
    onSelectStorageTarget: (StorageTarget) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRequestEnableOtg: () -> Unit = {},
    onRefreshUsb: () -> Unit,
    onMigrateLocalToUsb: () -> Unit,
    onStartBiliQrLogin: () -> Unit,
    onCancelBiliQrLogin: () -> Unit,
    onLogoutBili: () -> Unit
) {
    val primaryUrl = hostUrls.firstOrNull()
    val qrImageBitmap = remember(primaryUrl) { primaryUrl?.let { generateQr(it)?.asImageBitmap() } }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Left: Hotspot QR Multi-Phone Ordering
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(KtvSurface)
                .border(1.dp, KtvBorderSubtle, RoundedCornerShape(16.dp))
                .padding(14.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, tint = KtvNeonCyan)
                    Text("户外多人扫码点歌", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = KtvTextPrimary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallPillButton("刷新IP", KtvSurfaceElevated, onClick = onRefreshIp)
                    SmallPillButton(
                        if (isServerRunning) "服务运行中" else "已关闭",
                        if (isServerRunning) KtvGreen else Color(0xFF64748B),
                        onClick = onToggleServer
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            if (isServerRunning && qrImageBitmap != null && primaryUrl != null) {
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = qrImageBitmap,
                        contentDescription = "扫码点歌二维码",
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    primaryUrl,
                    color = KtvNeonCyan,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "户外玩法：本机开启「个人热点」（或连同一 Wi-Fi），好友手机连上来后用微信/浏览器扫码，即可直接点离线歌、联网搜歌缓存、切歌、发喝彩弹幕！",
                    color = KtvTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp
                )
            } else {
                Spacer(Modifier.height(24.dp))
                Icon(Icons.Default.WifiTethering, contentDescription = null, tint = KtvGold, modifier = Modifier.size(44.dp))
                Spacer(Modifier.height(8.dp))
                Text("未检测到局域网/热点 IP", color = KtvTextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("请开启设备「个人热点」或连接 Wi-Fi，然后点击上方「刷新IP」。", color = KtvTextSecondary, fontSize = 12.sp)
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = KtvBorderSubtle)
            Spacer(Modifier.height(12.dp))

            // Optional Bilibili Account Login Card (Unlocks 1080P HD)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (biliAccount.isLoggedIn) KtvSuccessBannerBg else KtvSurfaceElevated)
                    .border(
                        1.dp,
                        if (biliAccount.isLoggedIn) KtvGreen.copy(alpha = 0.55f) else KtvBorderSubtle,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.HighQuality,
                            contentDescription = null,
                            tint = if (biliAccount.isLoggedIn) KtvGreen else KtvNeonPink,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            "B 站高清画质解锁（可选）",
                            color = KtvTextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (biliAccount.isLoggedIn) {
                        SmallPillButton("退出登录", Color(0xFF475569), onClick = onLogoutBili)
                    } else {
                        SmallPillButton("扫码登录 1080P", KtvNeonPink, onClick = onStartBiliQrLogin)
                    }
                }
                Text(
                    text = if (biliAccount.isLoggedIn) {
                        "已登录：${biliAccount.uname} · 在线播放与下载已解锁真 1080P 超清画质！"
                    } else {
                        "当前为免登录 720P DASH 高清模式；用普通免费 B 站账号扫码登录一次，即可永久解锁真 1080P 超清画质。"
                    },
                    color = if (biliAccount.isLoggedIn) KtvGreen else KtvTextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }

        // Right: Theme Skin + External USB Expansion Library + Scoring Engine & Speaker Setup
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(KtvSurface)
                .border(1.dp, KtvBorderSubtle, RoundedCornerShape(16.dp))
                .padding(14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // --- Theme Skin Switch (Dark / Light) ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (isLightTheme) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = null,
                        tint = KtvGold
                    )
                    Text("界面皮肤（黑/白主题）", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = KtvTextPrimary)
                }
                Text(
                    if (isLightTheme) "当前：清爽白" else "当前：暗夜黑",
                    color = KtvTextSecondary,
                    fontSize = 11.sp
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val darkSelected = !isLightTheme
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (darkSelected) KtvNeonPink.copy(alpha = 0.18f) else KtvSurfaceElevated)
                        .border(
                            1.dp,
                            if (darkSelected) KtvNeonPink else KtvBorderSubtle,
                            RoundedCornerShape(10.dp)
                        )
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            focusedScale = 1.03f,
                            onClick = { onSelectLightTheme(false) }
                        )
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.DarkMode,
                        contentDescription = null,
                        tint = if (darkSelected) KtvNeonPink else KtvTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "暗夜黑皮肤",
                        color = if (darkSelected) KtvTextPrimary else KtvTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (isLightTheme) KtvNeonCyan.copy(alpha = 0.16f) else KtvSurfaceElevated)
                        .border(
                            1.dp,
                            if (isLightTheme) KtvNeonCyan else KtvBorderSubtle,
                            RoundedCornerShape(10.dp)
                        )
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            focusedScale = 1.03f,
                            onClick = { onSelectLightTheme(true) }
                        )
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        Icons.Default.LightMode,
                        contentDescription = null,
                        tint = if (isLightTheme) KtvNeonCyan else KtvTextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "清爽白皮肤",
                        color = if (isLightTheme) KtvTextPrimary else KtvTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = KtvBorderSubtle)
            Spacer(Modifier.height(12.dp))

            // --- USB Storage & Expansion Library Card ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = KtvNeonCyan)
                    Text("U 盘扩容曲库与存储设置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = KtvTextPrimary)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (oplusOtgState.isSupported && activeUsbVolume == null) {
                        if (!oplusOtgState.isEnabled) {
                            SmallPillButton("开启OTG", KtvNeonCyan, onClick = onRequestEnableOtg)
                        } else {
                            Text("OTG已开", color = KtvGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    SmallPillButton("检测U盘", KtvSurfaceElevated, onClick = onRefreshUsb)
                    if (!hasStoragePermission) {
                        SmallPillButton("授予权限", KtvNeonPink, onClick = onRequestStoragePermission)
                    } else {
                        Text("权限已开", color = KtvGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // USB Connection Status Strip
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (activeUsbVolume != null) KtvUsbBannerBg else KtvSurfaceElevated)
                    .border(
                        1.dp,
                        if (activeUsbVolume != null) KtvNeonCyan.copy(alpha = 0.5f) else KtvBorderSubtle,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (activeUsbVolume != null) {
                    val freeGb = activeUsbVolume.freeBytes / (1024.0 * 1024.0 * 1024.0)
                    val totalGb = activeUsbVolume.totalBytes / (1024.0 * 1024.0 * 1024.0)
                    Text(
                        "已连接：${activeUsbVolume.label}（U 盘全盘可播曲目共 $usbSongCount 首）",
                        color = KtvNeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        String.format("下载目录：%s · 剩余 %.1f GB / 共 %.1f GB", activeUsbVolume.libraryPath, freeGb, totalGb),
                        color = KtvTextSecondary,
                        fontSize = 11.sp
                    )
                } else {
                    Text(
                        "未检测到外接 U 盘",
                        color = KtvTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "插上 U 盘（推荐 exFAT/FAT32）后会自动扫描 WildKTV/ 及全盘 MP4/MP3 等可播放音视频，拔下自动隐藏，家人使用零门槛。",
                        color = KtvTextSecondary,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            Spacer(Modifier.height(8.dp))

            // Manual Download Destination Toggle (Internal vs USB)
            Text("联网下载默认保存到：", color = KtvTextSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StorageTarget.entries.forEach { target ->
                    val selected = target == storageTarget
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) KtvNeonCyan.copy(alpha = 0.18f) else KtvSurfaceElevated)
                            .border(
                                1.dp,
                                if (selected) KtvNeonCyan else KtvBorderSubtle,
                                RoundedCornerShape(10.dp)
                            )
                            .tvFocusable(
                                shape = RoundedCornerShape(10.dp),
                                focusedScale = 1.03f,
                                onClick = { onSelectStorageTarget(target) }
                            )
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            if (target == StorageTarget.USB) Icons.Default.Usb else Icons.Default.PhoneAndroid,
                            contentDescription = null,
                            tint = if (selected) KtvNeonCyan else KtvTextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            target.label,
                            color = if (selected) KtvTextPrimary else KtvTextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // One-click Deduplicating Migration Button / Progress
            if (migrationState != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvWarnBannerBg)
                        .border(1.dp, KtvGold.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        migrationState.statusText,
                        color = KtvGold,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (migrationState.totalCount > 0) {
                                migrationState.currentIndex.toFloat() / migrationState.totalCount.toFloat()
                            } else 0f
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp)),
                        color = KtvGold,
                        trackColor = Color.White.copy(alpha = 0.15f)
                    )
                }
            } else {
                val canMigrate = activeUsbVolume != null && hasStoragePermission && localSongCount > 0
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            focusedScale = 1.03f,
                            enabled = canMigrate,
                            onClick = onMigrateLocalToUsb
                        )
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canMigrate) KtvViolet else KtvSurfaceElevated)
                        .padding(vertical = 10.dp, horizontal = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            Icons.Default.DriveFileMove,
                            contentDescription = null,
                            tint = if (canMigrate) Color.White else KtvTextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = when {
                                localSongCount == 0 -> "本机暂无待迁移歌曲"
                                activeUsbVolume == null -> "插上 U 盘可一键迁移本机 $localSongCount 首歌（自动去重）"
                                !hasStoragePermission -> "请先授予权限再迁移本机 $localSongCount 首歌"
                                else -> "一键迁移本机 $localSongCount 首歌到 U 盘（自动去重）"
                            },
                            color = if (canMigrate) Color.White else KtvTextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = KtvBorderSubtle)
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = KtvNeonPink)
                    Text("实时评分模式设置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = KtvTextPrimary)
                }
                if (!hasMicPermission) {
                    SmallPillButton("授权麦克风", KtvNeonPink, onClick = onRequestMicPermission)
                } else {
                    Text("麦克风已就绪", color = KtvGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }

            Spacer(Modifier.height(10.dp))

            ScoringMode.entries.forEach { mode ->
                val selected = mode == scoringMode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) KtvNeonPink.copy(alpha = 0.16f) else KtvSurfaceElevated)
                        .border(
                            1.dp,
                            if (selected) KtvNeonPink else KtvBorderSubtle,
                            RoundedCornerShape(12.dp)
                        )
                        .tvFocusable(
                            shape = RoundedCornerShape(12.dp),
                            focusedScale = 1.02f,
                            onClick = { onSelectScoringMode(mode) }
                        )
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = null,
                        colors = RadioButtonDefaults.colors(selectedColor = KtvNeonPink)
                    )
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(mode.label, color = KtvTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(mode.desc, color = KtvTextSecondary, fontSize = 11.sp)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            // Hardware wiring guide card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(KtvGuideBannerBg)
                    .border(1.dp, KtvNeonCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Text("🔊 户外音响零延迟最佳实践", color = KtvNeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "1. 伴奏：手机蓝牙连音响（或用 3.5mm 耳机孔插 AUX 线，零延迟更稳）。\n" +
                        "2. 人声：2 支无线话筒直连音响内部混响芯片，与音乐一起从大喇叭放出来。\n" +
                        "3. 伴奏切换：播放页点底部「原唱 / 纯伴奏」一键无缝切换双轨伴奏。",
                    color = KtvTextSecondary,
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }

    // Bilibili QR Login Dialog (TV-remote friendly)
    if (biliQrSession != null || biliQrStatus.isNotBlank()) {
        val loginQrImageBitmap = remember(biliQrSession?.qrUrl) {
            biliQrSession?.qrUrl?.let { generateQr(it)?.asImageBitmap() }
        }
        val closeFocusRequester = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = onCancelBiliQrLogin,
            containerColor = KtvSurface,
            title = {
                Text(
                    "手机 B 站扫码登录（解锁 1080P）",
                    color = KtvTextPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (loginQrImageBitmap != null) {
                        Box(
                            modifier = Modifier
                                .size(196.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White)
                                .padding(8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = loginQrImageBitmap,
                                contentDescription = "B站登录二维码",
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier.size(196.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = KtvNeonPink)
                        }
                    }
                    Text(
                        biliQrStatus.ifBlank { "请打开手机「哔哩哔哩」App 扫一扫" },
                        color = KtvNeonCyan,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "普通免费账号即可解锁 1080P（无需大会员），登录凭据仅保存在本机。",
                        color = KtvTextSecondary,
                        fontSize = 11.sp
                    )
                }
            },
            dismissButton = {
                val windowInfo = LocalWindowInfo.current
                LaunchedEffect(windowInfo.isWindowFocused) {
                    if (windowInfo.isWindowFocused) {
                        kotlinx.coroutines.delay(30)
                        runCatching { closeFocusRequester.requestFocus() }
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvSurfaceElevated)
                        .focusRequester(closeFocusRequester)
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = onCancelBiliQrLogin
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("取消", color = KtvTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            },
            confirmButton = {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(KtvNeonPink)
                        .tvFocusable(
                            shape = RoundedCornerShape(10.dp),
                            onClick = onStartBiliQrLogin
                        )
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Text("刷新二维码", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
