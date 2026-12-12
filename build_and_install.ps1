$ErrorActionPreference = "Stop"

$env:JAVA_HOME = "C:\Users\12724\AppData\Local\JDK17\jdk-17.0.21.1+2"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"
$gradle = "$env:LOCALAPPDATA\Gradle\gradle-8.7\bin\gradle.bat"

$adb = "$env:ANDROID_HOME\platform-tools\adb.exe"
if (-not (Test-Path $adb)) {
    $adb = (Get-Command adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
}

Write-Host "=== 1. Building WildKTV V3 APK ===" -ForegroundColor Cyan
& $gradle :app:assembleDebug --no-daemon

$apk = Join-Path $PSScriptRoot "app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path $apk)) {
    throw "APK not found at $apk"
}
Write-Host "APK Ready: $apk" -ForegroundColor Green

if ($adb) {
    Write-Host "=== 2. Installing on Redmi K20 Pro ===" -ForegroundColor Cyan
    & $adb devices
    & $adb install -r $apk
    & $adb shell monkey -p com.wildktv.app -c android.intent.category.LAUNCHER 1
} else {
    Write-Host "ADB not found; please install APK manually: $apk" -ForegroundColor Yellow
}
