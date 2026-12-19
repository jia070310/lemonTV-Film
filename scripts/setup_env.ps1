# lemon-MarcoTV local build environment (Windows PowerShell)
# Usage: . .\scripts\setup_env.ps1

$ErrorActionPreference = 'Stop'

$jdkDefault = 'D:\Sdk\jdk-17'
$sdkDefault = 'D:\Sdk\android'
$btDefault = 'D:\Sdk\android\build-tools\35.0.0'

if (-not $env:JAVA_HOME -or -not (Test-Path $env:JAVA_HOME)) {
    $env:JAVA_HOME = $jdkDefault
}
if (-not $env:MARCOMOVIE_JDK -or -not (Test-Path $env:MARCOMOVIE_JDK)) {
    $env:MARCOMOVIE_JDK = $env:JAVA_HOME
}
if (-not $env:ANDROID_HOME -or -not (Test-Path $env:ANDROID_HOME)) {
    $env:ANDROID_HOME = $sdkDefault
}
$env:ANDROID_SDK_ROOT = $env:ANDROID_HOME
if (-not $env:MARCOMOVIE_BUILD_TOOLS -or -not (Test-Path $env:MARCOMOVIE_BUILD_TOOLS)) {
    $env:MARCOMOVIE_BUILD_TOOLS = $btDefault
}
$ndkDefault = Join-Path $env:ANDROID_HOME 'ndk\28.2.13676358'
if (-not $env:ANDROID_NDK_HOME -or -not (Test-Path $env:ANDROID_NDK_HOME)) {
    $env:ANDROID_NDK_HOME = $ndkDefault
}
$env:ANDROID_NDK_ROOT = $env:ANDROID_NDK_HOME

$pt = Join-Path $env:ANDROID_HOME 'platform-tools'
$jdkBin = Join-Path $env:JAVA_HOME 'bin'
foreach ($dir in @($pt, $jdkBin)) {
    if ((Test-Path $dir) -and ($env:Path -notlike "*$dir*")) {
        $env:Path = "$dir;$env:Path"
    }
}

Write-Host 'lemon-MarcoTV env ready'
Write-Host "  JAVA_HOME              = $env:JAVA_HOME"
Write-Host "  MARCOMOVIE_JDK         = $env:MARCOMOVIE_JDK"
Write-Host "  ANDROID_HOME           = $env:ANDROID_HOME"
Write-Host "  MARCOMOVIE_BUILD_TOOLS = $env:MARCOMOVIE_BUILD_TOOLS"
Write-Host "  ANDROID_NDK_HOME       = $env:ANDROID_NDK_HOME"

$checks = @(
    (Join-Path $env:JAVA_HOME 'bin\java.exe'),
    (Join-Path $env:MARCOMOVIE_BUILD_TOOLS 'aapt2.exe'),
    (Join-Path $env:MARCOMOVIE_BUILD_TOOLS 'lib\d8.jar'),
    (Join-Path $env:MARCOMOVIE_BUILD_TOOLS 'lib\apksigner.jar'),
    (Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'),
    (Join-Path $env:ANDROID_NDK_HOME 'source.properties')
)
$missing = @($checks | Where-Object { -not (Test-Path $_) })
if ($missing.Count -gt 0) {
    Write-Warning "Missing tools:`n  $($missing -join "`n  ")"
    exit 1
}
Write-Host '  tools OK'
