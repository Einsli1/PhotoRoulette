# PhotoRoulette signing-key helper.
#
#   .\sync_signing.ps1                    # show which key is used + its fingerprints
#   .\sync_signing.ps1 -Export D:\keys    # package keystore + keystore.properties for another machine
#   .\sync_signing.ps1 -Import D:\keys    # install that package on THIS (new) machine
#
# -KeystorePath <file> overrides the keystore location (default %USERPROFILE%\.android\photoroulette.jks).
# Keep it in sync with `storeFile` in keystore.properties.
#
# Why this exists: the APK signature must be identical on every machine you build on.
# A different signature means `adb install -r` fails with INSTALL_FAILED_UPDATE_INCOMPATIBLE,
# and the only "fix" is uninstalling -- which wipes Room, DataStore, stats and history.
# A signature is just key file + alias + password: copy all three and it matches.
#
# After importing on the new machine, run `.\sync_signing.ps1` on BOTH machines and
# compare the printed SHA256 -- identical means identical signing.
#
# ASCII only on purpose: PowerShell 5.1 reads non-BOM files as GBK and chokes on
# Chinese characters in script bodies (see AGENTS.md pitfall about .ps1 + BOM).

param(
    [string]$Export,
    [string]$Import,
    [string]$KeystorePath
)

$ErrorActionPreference = 'Continue'

if (-not $env:JAVA_HOME -and (Test-Path 'E:\android studio\jbr')) { $env:JAVA_HOME = 'E:\android studio\jbr' }
if (-not $env:ANDROID_HOME) { $env:ANDROID_HOME = 'C:\Users\Einsli\AppData\Local\Android\Sdk' }

$ksPath    = if ($KeystorePath) { $KeystorePath } else { "$env:USERPROFILE\.android\photoroulette.jks" }
$propsPath = "$PSScriptRoot\keystore.properties"
$ksName    = 'photoroulette.jks'
$propsName = 'keystore.properties'

function Get-PropValue([string]$file, [string]$key, [string]$fallback) {
    if (-not (Test-Path $file)) { return $fallback }
    foreach ($line in Get-Content $file) {
        if ($line -match "^\s*$key\s*=\s*(.*)$") {
            $v = $Matches[1].Trim()
            if ($v) { return $v }
        }
    }
    return $fallback
}

function Get-KeytoolPath {
    if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\bin\keytool.exe")) { return "$env:JAVA_HOME\bin\keytool.exe" }
    if (Test-Path 'E:\android studio\jbr\bin\keytool.exe') { return 'E:\android studio\jbr\bin\keytool.exe' }
    return 'keytool'
}

# 1C106782... -> 1C:10:67:82:... so keytool and apksigner output can be compared as text.
function Format-CertHex([string]$hex) {
    $h = ($hex -replace '[^0-9a-fA-F]', '').ToUpper()
    $parts = @()
    for ($i = 0; $i -lt $h.Length; $i += 2) { $parts += $h.Substring($i, 2) }
    return ($parts -join ':')
}

function Show-KeystoreInfo([string]$path) {
    if (-not (Test-Path $path)) {
        Write-Host "  keystore NOT FOUND: $path" -ForegroundColor Red
        return
    }
    $alias = Get-PropValue $propsPath 'keyAlias' 'androiddebugkey'
    $pass  = Get-PropValue $propsPath 'storePassword' 'android'
    Write-Host "  keystore    : $path"
    Write-Host ("  file SHA256 : " + (Get-FileHash $path -Algorithm SHA256).Hash)
    $out = & (Get-KeytoolPath) -list -v -keystore $path -storepass $pass -alias $alias 2>$null | Out-String
    if ($out -match 'SHA256:\s*([0-9A-Fa-f:]{20,})') { Write-Host "  cert SHA256 : $($Matches[1])" }
    elseif ($out -match 'SHA256:\s*([0-9a-fA-F]+)')   { Write-Host "  cert SHA256 : $(Format-CertHex $Matches[1])" }
    if ($out -match 'SHA1:\s*([0-9A-Fa-f:]{20,})')   { Write-Host "  cert SHA1   : $($Matches[1])" }
    if ($out -match '(?i)Alias name:\s*(\S+)')        { Write-Host "  alias       : $($Matches[1])" }
}

function Show-ApkInfo([string]$apk) {
    $buildTools = Get-ChildItem "$env:ANDROID_HOME\build-tools" -Directory -ErrorAction SilentlyContinue |
        Sort-Object { [version]$_.Name } -Descending | Select-Object -First 1
    if (-not $buildTools) { Write-Host "  $apk (no build-tools, cannot inspect)" -ForegroundColor Yellow; return }
    $out = & "$($buildTools.FullName)\apksigner.bat" verify --print-certs $apk 2>$null | Out-String
    $digest = ''
    if ($out -match 'SHA-256 digest:\s*([0-9a-fA-F]+)') { $digest = Format-CertHex $Matches[1] }
    if ($digest) { Write-Host "  $apk`n    signer SHA256 : $digest" }
    else         { Write-Host "  $apk`n    UNSIGNED or unreadable" -ForegroundColor Yellow }
}

# ---- Import -----------------------------------------------------------------
if ($Import) {
    $srcKs    = Join-Path $Import $ksName
    $srcProps = Join-Path $Import $propsName
    if (-not (Test-Path $srcKs) -or -not (Test-Path $srcProps)) {
        Write-Host "Import failed: need both files in $Import" -ForegroundColor Red
        Write-Host "  missing: $(if (-not (Test-Path $srcKs)) { $srcKs } else { $srcProps })"
        exit 1
    }
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $androidDir = Split-Path $ksPath -Parent
    if (-not (Test-Path $androidDir)) { New-Item -ItemType Directory -Path $androidDir -Force | Out-Null }
    foreach ($pair in @(, @($ksPath, $srcKs)) + @(, @($propsPath, $srcProps))) {
        if (Test-Path $pair[0]) {
            Copy-Item $pair[0] "$($pair[0]).bak-$stamp" -Force
            Write-Host "  backed up: $($pair[0]).bak-$stamp"
        }
        Copy-Item $pair[1] $pair[0] -Force
        Write-Host "  installed: $($pair[0])" -ForegroundColor Green
    }
    Write-Host ''
    Write-Host 'Imported. Now verify the fingerprint below matches the other machine:' -ForegroundColor Cyan
    Show-KeystoreInfo $ksPath
    exit 0
}

# ---- Export -----------------------------------------------------------------
if ($Export) {
    $missing = @()
    foreach ($f in @($ksPath, $propsPath)) { if (-not (Test-Path $f)) { $missing += $f } }
    if ($missing.Count -gt 0) {
        Write-Host 'Export failed, missing:' -ForegroundColor Red
        $missing | ForEach-Object { Write-Host "  $_" }
        exit 1
    }
    if (-not (Test-Path $Export)) { New-Item -ItemType Directory -Path $Export -Force | Out-Null }
    Copy-Item $ksPath (Join-Path $Export $ksName) -Force
    Copy-Item $propsPath (Join-Path $Export $propsName) -Force
    Write-Host "Exported to $Export :" -ForegroundColor Green
    Write-Host "  $ksName"
    Write-Host "  $propsName"
    Write-Host ''
    Write-Host 'On the other machine, from the project folder:'
    Write-Host "  .\sync_signing.ps1 -Import `"$Export`""
    Write-Host 'Then run .\sync_signing.ps1 on BOTH machines and compare cert SHA256.'
    Write-Host ''
    Write-Host 'Keep that folder private: whoever holds the .jks can sign an APK that'
    Write-Host 'installs over yours (same signature, higher versionCode) and reads your data.'
    exit 0
}

# ---- Default: report --------------------------------------------------------
Write-Host '=== PhotoRoulette signing key ===' -ForegroundColor Cyan
Show-KeystoreInfo $ksPath
Write-Host ''
Write-Host '=== built APKs ===' -ForegroundColor Cyan
$apks = @(
    "$PSScriptRoot\app\build\outputs\apk\release\app-release.apk",
    "$PSScriptRoot\app\build\outputs\apk\release\app-release-signed.apk",
    "$PSScriptRoot\app\build\outputs\apk\debug\app-debug.apk"
)
$found = $false
foreach ($a in $apks) { if (Test-Path $a) { $found = $true; Show-ApkInfo $a } }
if (-not $found) { Write-Host '  (no APK built yet)' }
Write-Host ''
Write-Host 'Every SHA256 above must be identical across machines.' -ForegroundColor Cyan
exit 0
