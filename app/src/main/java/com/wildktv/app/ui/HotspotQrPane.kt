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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wildktv.app.data.MigrationState
import com.wildktv.app.data.ScoringMode
import com.wildktv.app.data.StorageTarget
import com.wildktv.app.data.UsbVolumeInfo
import com.wildktv.app.ui.theme.*

@Composable
fun HotspotQrPane(
    isServerRunning: Boolean,
    hostUrls: List<String>,
    scoringMode: ScoringMode,
    hasMicPermission: Boolean,
    storageTarget: StorageTarget,
    hasStoragePermission: Boolean,
    activeUsbVolume: UsbVolumeInfo?,
    usbSongCount: Int,
    localSongCount: Int,
    migrationState: MigrationState?,
    generateQr: (String) -> Bitmap?,
    onToggleServer: () -> Unit,
    onRefreshIp: () -> Unit,
    onSelectScoringMode: (ScoringMode) -> Unit,
    onRequestMicPermission: () -> Unit,
    onSelectStorageTarget: (StorageTarget) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onRefreshUsb: () -> Unit,
    onMigrateLocalToUsb: () -> Unit
) {
    val primaryUrl = hostUrls.firstOrNull()
    val qrBitmap = remember(primaryUrl) { primaryUrl?.let { generateQr(it) } }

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
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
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
                    Text("户外多人扫码点歌", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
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

            if (isServerRunning && qrBitmap != null && primaryUrl != null) {
                Box(
                    modifier = Modifier
                        .size(164.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White)
                        .padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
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
                Text("未检测到局域网/热点 IP", color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text("请开启红米 K20 Pro 的「个人热点」或连接 Wi-Fi，然后点击上方「刷新IP」。", color = KtvTextSecondary, fontSize = 12.sp)
            }
        }

        // Right: External USB Expansion Library + Scoring Engine & Speaker Setup
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(KtvSurface)
                .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(16.dp))
                .padding(14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // --- USB Storage & Expansion Library Card ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.Usb, contentDescription = null, tint = KtvNeonCyan)
                    Text("U 盘扩容曲库与存储设置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    .background(if (activeUsbVolume != null) Color(0xFF0E2536) else KtvSurfaceElevated)
                    .border(
                        1.dp,
                        if (activeUsbVolume != null) KtvNeonCyan.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.08f),
                        RoundedCornerShape(12.dp)
                    )
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (activeUsbVolume != null) {
                    val freeGb = activeUsbVolume.freeBytes / (1024.0 * 1024.0 * 1024.0)
                    val totalGb = activeUsbVolume.totalBytes / (1024.0 * 1024.0 * 1024.0)
                    Text(
                        "已连接：${activeUsbVolume.label}（扫描 WildKTV/ 共 $usbSongCount 首）",
                        color = KtvNeonCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        String.format("目录：%s · 剩余 %.1f GB / 共 %.1f GB", activeUsbVolume.libraryPath, freeGb, totalGb),
                        color = KtvTextSecondary,
                        fontSize = 11.sp
                    )
                } else {
                    Text(
                        "未检测到外接 U 盘",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "插上 U 盘（推荐 exFAT/FAT32）后会自动扫描根目录 WildKTV/ 里的歌曲，拔下自动隐藏，家人使用零门槛。",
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
                                if (selected) KtvNeonCyan else Color.White.copy(alpha = 0.08f),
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
                            color = if (selected) Color.White else KtvTextSecondary,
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
                        .background(Color(0xFF1A2438))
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
                Button(
                    onClick = onMigrateLocalToUsb,
                    enabled = canMigrate,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = KtvViolet,
                        disabledContainerColor = KtvSurfaceElevated
                    ),
                    contentPadding = PaddingValues(vertical = 8.dp, horizontal = 12.dp)
                ) {
                    Icon(Icons.Default.DriveFileMove, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = when {
                            localSongCount == 0 -> "本机暂无待迁移歌曲"
                            activeUsbVolume == null -> "插上 U 盘可一键迁移本机 $localSongCount 首歌（自动去重）"
                            !hasStoragePermission -> "请先授予权限再迁移本机 $localSongCount 首歌"
                            else -> "一键迁移本机 $localSongCount 首歌到 U 盘（自动去重）"
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f))
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Default.GraphicEq, contentDescription = null, tint = KtvNeonPink)
                    Text("实时评分模式设置", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                        .background(if (selected) KtvNeonPink.copy(alpha = 0.18f) else KtvSurfaceElevated)
                        .border(
                            1.dp,
                            if (selected) KtvNeonPink else Color.White.copy(alpha = 0.08f),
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
                        Text(mode.label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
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
                    .background(Color(0xFF102033))
                    .border(1.dp, KtvNeonCyan.copy(alpha = 0.25f), RoundedCornerShape(12.dp))
                    .padding(10.dp)
            ) {
                Text("🔊 户外音响零延迟最佳实践", color = KtvNeonCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "1. 伴奏：手机蓝牙连音响（或用 3.5mm 耳机孔插 AUX 线，零延迟更稳）。\n" +
                        "2. 人声：2 支无线话筒直连音响内部混响芯片，与音乐一起从大喇叭放出来。\n" +
                        "3. 伴奏切换：播放页点底部「原唱 / 纯伴奏」一键无缝切换双轨伴奏。",
                    color = Color(0xFFCBD5E1),
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                )
            }
        }
    }
}
