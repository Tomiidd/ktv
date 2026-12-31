package com.wildktv.app

import android.Manifest
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wildktv.app.ui.KtvMainScreen
import com.wildktv.app.ui.KtvViewModel
import com.wildktv.app.ui.PhonePortraitScreen
import com.wildktv.app.ui.theme.WildKtvTheme

class MainActivity : ComponentActivity() {

    private val viewModel: KtvViewModel by viewModels()
    private var useLandscapeConsole: Boolean = true
    private var isPhoneLandscapePlayer: Boolean = false

    private fun detectUseLandscapeConsole(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        val isTvUiMode = uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
        val hasLeanback = packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
        val isTablet = resources.configuration.smallestScreenWidthDp >= 600
        return isTvUiMode || hasLeanback || isTablet
    }

    private val micPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.updateMicPermission(granted)
        if (granted) {
            viewModel.showToast("麦克风已授权，实时评分已启用！")
        } else {
            viewModel.showToast("未授予麦克风权限，实时评分将暂停")
        }
    }

    private val localVideoPicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importLocalMediaUri(uri)
        }
    }

    private val storagePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refreshUsbStorage(announce = true, forceRescan = true)
    }

    private val otgSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.onReturnedFromOtgSettings()
    }

    private var storageVolumeCallback: Any? = null

    private val usbMediaReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_MEDIA_MOUNTED -> viewModel.onUsbVolumeMounted()
                Intent.ACTION_MEDIA_UNMOUNTED,
                Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_REMOVED,
                Intent.ACTION_MEDIA_BAD_REMOVAL -> viewModel.onUsbVolumeUnmounted()
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> viewModel.scheduleUsbRescanDelayed(announce = true)
                UsbManager.ACTION_USB_DEVICE_DETACHED -> viewModel.onUsbVolumeUnmounted()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        useLandscapeConsole = detectUseLandscapeConsole()

        // Keep screen on; lock TV/tablet to immersive landscape KTV kiosk, phone defaults to clean portrait
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (useLandscapeConsole) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            hideSystemBars()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            showSystemBars()
        }

        // Check & request mic permission for V2 real-time scoring
        val hasMic = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        viewModel.updateMicPermission(hasMic)
        if (!hasMic) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        registerUsbReceivers()

        setContent {
            val isLightTheme by viewModel.isLightTheme.collectAsState()
            LaunchedEffect(isLightTheme, useLandscapeConsole, isPhoneLandscapePlayer) {
                if (!useLandscapeConsole && !isPhoneLandscapePlayer) {
                    val insetsController = WindowInsetsControllerCompat(window, window.decorView)
                    insetsController.isAppearanceLightStatusBars = isLightTheme
                    insetsController.isAppearanceLightNavigationBars = isLightTheme
                }
            }
            WildKtvTheme(isLightTheme = isLightTheme) {
                val onImportLocal = {
                    localVideoPicker.launch(arrayOf("video/*", "audio/*"))
                }
                val onRequestMic = {
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
                val onRequestStorage = {
                    runCatching {
                        storagePermissionLauncher.launch(viewModel.buildStoragePermissionIntent())
                    }.onFailure {
                        viewModel.showToast("无法自动打开权限页，请在系统设置中授予星野KTV存储权限")
                    }
                    Unit
                }
                val onRequestOtg = {
                    viewModel.requestEnableOtg {
                        runCatching {
                            otgSettingsLauncher.launch(viewModel.buildOtgSettingsIntent())
                        }.onFailure {
                            viewModel.showToast("请手动打开手机「设置 → 系统设置 → OTG 连接」")
                        }
                    }
                }

                if (useLandscapeConsole) {
                    KtvMainScreen(
                        vm = viewModel,
                        onImportLocalClick = onImportLocal,
                        onRequestMicPermission = onRequestMic,
                        onRequestStoragePermission = onRequestStorage,
                        onRequestEnableOtg = onRequestOtg
                    )
                } else {
                    PhonePortraitScreen(
                        vm = viewModel,
                        onImportLocalClick = onImportLocal,
                        onRequestMicPermission = onRequestMic,
                        onRequestStoragePermission = onRequestStorage,
                        onRequestEnableOtg = onRequestOtg,
                        onSetLandscapePlayer = { landscape ->
                            setPhoneLandscapePlayer(landscape)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        viewModel.onAppBackgrounded()
    }

    override fun onDestroy() {
        if (isFinishing) {
            viewModel.stopPlaybackCompletely()
        }
        runCatching { unregisterReceiver(usbMediaReceiver) }
        unregisterStorageVolumeCallback()
        super.onDestroy()
    }

    private fun registerUsbReceivers() {
        val mediaFilter = IntentFilter().apply {
            addAction(Intent.ACTION_MEDIA_MOUNTED)
            addAction(Intent.ACTION_MEDIA_UNMOUNTED)
            addAction(Intent.ACTION_MEDIA_EJECT)
            addAction(Intent.ACTION_MEDIA_REMOVED)
            addAction(Intent.ACTION_MEDIA_BAD_REMOVAL)
            addDataScheme("file")
        }
        val usbFilter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(usbMediaReceiver, mediaFilter, Context.RECEIVER_EXPORTED)
            registerReceiver(usbMediaReceiver, usbFilter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(usbMediaReceiver, mediaFilter)
            @Suppress("DEPRECATION")
            registerReceiver(usbMediaReceiver, usbFilter)
        }
        registerStorageVolumeCallback()
    }

    private fun registerStorageVolumeCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
            val cb = object : StorageManager.StorageVolumeCallback() {
                override fun onStateChanged(volume: StorageVolume) {
                    if (!volume.isRemovable || volume.isPrimary) return
                    when (volume.state) {
                        Environment.MEDIA_MOUNTED -> viewModel.onUsbVolumeMounted()
                        Environment.MEDIA_UNMOUNTED,
                        Environment.MEDIA_REMOVED,
                        Environment.MEDIA_EJECTING,
                        Environment.MEDIA_BAD_REMOVAL -> viewModel.onUsbVolumeUnmounted()
                    }
                }
            }
            sm.registerStorageVolumeCallback(ContextCompat.getMainExecutor(this), cb)
            storageVolumeCallback = cb
        }
    }

    private fun unregisterStorageVolumeCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val cb = storageVolumeCallback as? StorageManager.StorageVolumeCallback ?: return
        runCatching {
            val sm = getSystemService(Context.STORAGE_SERVICE) as StorageManager
            sm.unregisterStorageVolumeCallback(cb)
        }
        storageVolumeCallback = null
    }

    private fun setPhoneLandscapePlayer(landscape: Boolean) {
        if (useLandscapeConsole) return
        if (isPhoneLandscapePlayer == landscape) return
        isPhoneLandscapePlayer = landscape
        if (landscape) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            hideSystemBars()
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            showSystemBars()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            if (useLandscapeConsole || isPhoneLandscapePlayer) {
                hideSystemBars()
            } else {
                showSystemBars()
            }
        }
    }

    private fun hideSystemBars() {
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun showSystemBars() {
        val insetsController = WindowInsetsControllerCompat(window, window.decorView)
        val lightBars = viewModel.isLightTheme.value
        insetsController.isAppearanceLightStatusBars = lightBars
        insetsController.isAppearanceLightNavigationBars = lightBars
        insetsController.show(WindowInsetsCompat.Type.systemBars())
    }
}
