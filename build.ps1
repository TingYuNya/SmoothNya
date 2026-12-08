$ErrorActionPreference = 'Stop'

$proj = Split-Path -Parent $MyInvocation.MyCommand.Path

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

$bt = "$sdk\build-tools\35.0.0"
$platform = "$sdk\platforms\android-35\android.jar"
if (-not (Test-Path $bt)) { throw "Android Build-Tools 35.0.0 not found at $bt" }
if (-not (Test-Path $platform)) { throw "Android Platform API 35 not found at $platform" }

# Auto-detect JDK (javac / keytool)
$javac = if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\javac.exe")) {
    "$env:JAVA_HOME\bin\javac.exe"
} else {
    (Get-Command javac -ErrorAction Stop).Source
}
$jdkBin = Split-Path -Parent $javac
$keytool = Join-Path $jdkBin 'keytool.exe'

$build = "$proj\build"
if (Test-Path $build) { Remove-Item -Recurse -Force $build }
New-Item -ItemType Directory -Force -Path "$build\res_flat","$build\gen","$build\obj","$build\dex" | Out-Null

Write-Host "[1/5] Compiling resources with aapt2..."
& "$bt\aapt2.exe" compile --dir "$proj\res" -o "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/5] Linking resources & generating R.java..."
& "$bt\aapt2.exe" link `
    -I $platform `
    --manifest "$proj\AndroidManifest.xml" `
    --java "$build\gen" `
    --min-sdk-version 30 `
    --target-sdk-version 35 `
    -o "$build\unsigned.apk" `
    "$build\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/5] Compiling Java sources..."
$javaFiles = @(Get-ChildItem "$proj\src","$build\gen" -Recurse -Filter '*.java' | ForEach-Object { $_.FullName })
& $javac -encoding UTF-8 -source 11 -target 11 -classpath $platform -d "$build\obj" @javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/5] Converting bytecode to DEX with d8..."
$classFiles = @(Get-ChildItem "$build\obj" -Recurse -Filter '*.class' | ForEach-Object { $_.FullName })
& "$bt\d8.bat" --min-api 30 --lib $platform --output "$build\dex" @classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/5] Packaging, aligning, and signing APK..."
Copy-Item "$build\unsigned.apk" "$build\unaligned.apk" -Force
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open("$build\unaligned.apk", 'Update')
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, "$build\dex\classes.dex", 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

& "$bt\zipalign.exe" -f -p 4 "$build\unaligned.apk" "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$ks = "$proj\debug.keystore"
if (-not (Test-Path $ks)) {
    & $keytool -genkeypair -v -keystore $ks -storepass android -alias hzlock -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=SmoothNya,O=TingYuNya,C=CN" | Out-Null
}

$outApk = "$proj\SmoothNya-Universal.apk"
& "$bt\apksigner.bat" sign --ks $ks --ks-pass pass:android --key-pass pass:android --out $outApk "$build\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }

Write-Host "BUILD SUCCESS: $outApk ($((Get-Item $outApk).Length) bytes)"
