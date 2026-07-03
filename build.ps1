param([switch]$Release)

$ErrorActionPreference = 'Stop'

$root = $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Program Files (x86)\Android\android-sdk' }
$buildTools = Get-ChildItem (Join-Path $sdk 'build-tools') -Directory |
    Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1 -ExpandProperty FullName
$platform = Get-ChildItem (Join-Path $sdk 'platforms') -Directory |
    Where-Object { $_.Name -match '^android-\d+$' } |
    Sort-Object { [int]($_.Name -replace 'android-', '') } -Descending | Select-Object -First 1
if (-not $buildTools -or -not $platform) { throw 'Android SDK build-tools/platform not found' }
$androidJar = Join-Path $platform.FullName 'android.jar'
$build = Join-Path $root 'build'
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'

if (Test-Path $build) {
    Remove-Item -LiteralPath $build -Recurse -Force
}
New-Item -ItemType Directory -Force $classes, $dex | Out-Null

$sources = Get-ChildItem (Join-Path $root 'src') -Recurse -Filter '*.java' |
    ForEach-Object { $_.FullName }
& javac -encoding UTF-8 -source 8 -target 8 -bootclasspath $androidJar -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

$classFiles = Get-ChildItem $classes -Recurse -Filter '*.class' |
    ForEach-Object { $_.FullName }
& (Join-Path $buildTools 'd8.bat') --lib $androidJar --min-api 16 --output $dex $classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

$unsigned = Join-Path $build 'xray-lite-unsigned.apk'
& (Join-Path $buildTools 'aapt.exe') package -f `
    -M (Join-Path $root 'AndroidManifest.xml') `
    -S (Join-Path $root 'res') `
    -A (Join-Path $root 'assets') `
    -I $androidJar `
    -F $unsigned
if ($LASTEXITCODE -ne 0) { throw 'aapt package failed' }

Copy-Item (Join-Path $dex 'classes.dex') (Join-Path $build 'classes.dex') -Force
Push-Location $build
try {
    & (Join-Path $buildTools 'aapt.exe') add 'xray-lite-unsigned.apk' 'classes.dex'
    if ($LASTEXITCODE -ne 0) { throw 'aapt add failed' }
    $nativeSource = Join-Path $root 'lib\armeabi-v7a\libhev-socks5-tunnel.so'
    if (Test-Path $nativeSource) {
        $nativeDir = Join-Path $build 'lib\armeabi-v7a'
        New-Item -ItemType Directory -Force $nativeDir | Out-Null
        Copy-Item $nativeSource (Join-Path $nativeDir 'libhev-socks5-tunnel.so') -Force
        & (Join-Path $buildTools 'aapt.exe') add 'xray-lite-unsigned.apk' 'lib/armeabi-v7a/libhev-socks5-tunnel.so'
        if ($LASTEXITCODE -ne 0) { throw 'aapt native add failed' }
    }
} finally {
    Pop-Location
}

$aligned = Join-Path $build 'xray-lite-aligned.apk'
& (Join-Path $buildTools 'zipalign.exe') -f 4 $unsigned $aligned
if ($LASTEXITCODE -ne 0) { throw 'zipalign failed' }

$keystore = Join-Path $env:USERPROFILE '.android\debug.keystore'
$storePass = 'android'
$keyPass = 'android'
$keyAlias = $null
$output = Join-Path $build 'xray-lite-debug.apk'
if ($Release) {
    if (-not $env:XRAYLITE_KEYSTORE -or -not $env:XRAYLITE_STORE_PASS -or
            -not $env:XRAYLITE_KEY_ALIAS -or -not $env:XRAYLITE_KEY_PASS) {
        throw 'Release signing requires XRAYLITE_KEYSTORE, XRAYLITE_STORE_PASS, XRAYLITE_KEY_ALIAS and XRAYLITE_KEY_PASS'
    }
    $keystore = $env:XRAYLITE_KEYSTORE
    $storePass = $env:XRAYLITE_STORE_PASS
    $keyPass = $env:XRAYLITE_KEY_PASS
    $keyAlias = $env:XRAYLITE_KEY_ALIAS
    $output = Join-Path $build 'xray-lite-release.apk'
}
$signArgs = @(
    'sign', '--ks', $keystore, '--ks-pass', "pass:$storePass",
    '--key-pass', "pass:$keyPass", '--out', $output
)
if ($keyAlias) { $signArgs += @('--ks-key-alias', $keyAlias) }
$signArgs += $aligned
& (Join-Path $buildTools 'apksigner.bat') @signArgs
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }

& (Join-Path $buildTools 'apksigner.bat') verify $output
if ($LASTEXITCODE -ne 0) { throw 'APK verify failed' }

Copy-Item $output (Join-Path $build 'xray-lite.apk') -Force
Get-Item $output | Select-Object FullName, Length, LastWriteTime
