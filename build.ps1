$ErrorActionPreference = 'Stop'

$proj = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $proj

# Auto-detect Android SDK
$sdkCandidates = @(
    $env:ANDROID_HOME,
    $env:ANDROID_SDK_ROOT,
    "$env:LOCALAPPDATA\Android\Sdk"
) | Where-Object { $_ -and (Test-Path $_) }

if ($sdkCandidates.Count -eq 0) {
    throw "Android SDK not found. Set ANDROID_HOME or ANDROID_SDK_ROOT."
}
$sdk = $sdkCandidates[0]
$env:ANDROID_HOME = $sdk

$ks = "$proj\debug.keystore"
if (-not (Test-Path $ks)) {
    $keytool = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\keytool.exe")) {
        "$env:JAVA_HOME\bin\keytool.exe"
    } else {
        (Get-Command keytool -ErrorAction Stop).Source
    }
    & $keytool -genkeypair -v -keystore $ks -storepass android -alias hzlock -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=SmoothNya,O=TingYuNya,C=CN" | Out-Null
}

Write-Host "[1/2] Building SmoothNya multi-module project with Gradle..."
& "$proj\gradlew.bat" :app:assembleRelease --no-daemon
if ($LASTEXITCODE -ne 0) { throw "Gradle assembleRelease failed" }

$builtApk = "$proj\app\build\outputs\apk\release\app-release.apk"
if (-not (Test-Path $builtApk)) {
    throw "Expected APK not found at $builtApk"
}

$outApk = "$proj\SmoothNya-Universal.apk"
Copy-Item $builtApk $outApk -Force

$bt = "$sdk\build-tools\35.0.0"
if (Test-Path "$bt\apksigner.bat") {
    Write-Host "[2/2] Verifying APK signature..."
    & "$bt\apksigner.bat" verify --print-certs $outApk
    if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }
}

Write-Host "BUILD SUCCESS: $outApk ($((Get-Item $outApk).Length) bytes)"
