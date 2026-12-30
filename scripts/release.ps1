<#
.SYNOPSIS
    Assemble Muse_Helm dual-platform GitHub Release assets and generate release-manifest.json.
.EXAMPLE
    .\scripts\release.ps1
    .\scripts\release.ps1 -DeployLocalDir "D:\Tools\HengApps\Muse_Helm"
    .\scripts\release.ps1 -WindowsOnly -PreviousManifest ".\dist\release\release-manifest.json"
    .\scripts\release.ps1 -Publish
#>
[CmdletBinding()]
param(
    [string]$Repo = "heng0426/Muse_Helm",
    [string]$Tag = "",
    [string]$WindowsExe = "D:\Develop\Build\cargo-target\muse_helm\release\Muse_Helm.exe",
    [string]$AndroidDistDir = "",
    [string]$OutDir = "",
    [switch]$WindowsOnly,
    [switch]$AndroidOnly,
    [string]$PreviousManifest = "",
    [string[]]$Changelog = @(),
    [string]$DeployLocalDir = "",
    [switch]$Publish
)

$ErrorActionPreference = "Stop"

if ($WindowsOnly -and $AndroidOnly) {
    throw "Cannot specify both -WindowsOnly and -AndroidOnly."
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
if ([string]::IsNullOrWhiteSpace($AndroidDistDir)) {
    $AndroidDistDir = Join-Path $RepoRoot "android\dist"
}
if ([string]::IsNullOrWhiteSpace($OutDir)) {
    $OutDir = Join-Path $RepoRoot "dist\release"
}

function Read-VersionProperties([string]$Path) {
    $map = @{}
    if (-not (Test-Path $Path)) { return $map }
    foreach ($line in Get-Content -Path $Path -Encoding UTF8) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith("#")) { continue }
        $idx = $trimmed.IndexOf("=")
        if ($idx -gt 0) {
            $k = $trimmed.Substring(0, $idx).Trim()
            $v = $trimmed.Substring($idx + 1).Trim()
            $map[$k] = $v
        }
    }
    return $map
}

function Get-FileMagicHex([string]$Path, [int]$Count) {
    $stream = [System.IO.File]::OpenRead($Path)
    try {
        $buf = New-Object byte[] $Count
        $read = $stream.Read($buf, 0, $Count)
        if ($read -lt $Count) { return "" }
        return ([System.BitConverter]::ToString($buf) -replace "-", "").ToLowerInvariant()
    } finally {
        $stream.Dispose()
    }
}

function Write-Utf8NoBom([string]$Path, [string]$Text) {
    $utf8 = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($Path, $Text, $utf8)
}

$tauriConfPath = Join-Path $RepoRoot "windows\src-tauri\tauri.conf.json"
$tauriConf = Get-Content -Path $tauriConfPath -Raw -Encoding UTF8 | ConvertFrom-Json
$winVersion = "$($tauriConf.version)".Trim()

$verProps = Read-VersionProperties (Join-Path $RepoRoot "android\version.properties")
$androidPropVersion = if ($verProps.ContainsKey("versionName")) { $verProps["versionName"] } else { $winVersion }

$releaseVersion = if (-not [string]::IsNullOrWhiteSpace($Tag)) {
    $Tag.Trim().TrimStart("v", "V")
} elseif ($AndroidOnly) {
    $androidPropVersion
} else {
    $winVersion
}
if ([string]::IsNullOrWhiteSpace($Tag)) {
    $Tag = "v$releaseVersion"
}

if ($Changelog.Count -eq 0 -and $verProps.ContainsKey("changelog")) {
    $Changelog = @($verProps["changelog"] -split "\|" | ForEach-Object { $_.Trim() } | Where-Object { $_.Length -gt 0 })
}

$prevObj = $null
if (-not [string]::IsNullOrWhiteSpace($PreviousManifest)) {
    if (-not (Test-Path $PreviousManifest)) {
        throw "Previous manifest not found: $PreviousManifest"
    }
    $prevObj = Get-Content -Path $PreviousManifest -Raw -Encoding UTF8 | ConvertFrom-Json
}

New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
$uploadFiles = New-Object System.Collections.Generic.List[string]

$windowsBlock = $null
if (-not $AndroidOnly) {
    if (-not (Test-Path $WindowsExe)) {
        throw "Windows release binary not found: $WindowsExe (run 'npm.cmd run tauri build' in windows/ first)"
    }
    $magic = Get-FileMagicHex -Path $WindowsExe -Count 2
    if ($magic -ne "4d5a") {
        throw "Invalid PE header in Windows binary: $WindowsExe"
    }
    $winDest = Join-Path $OutDir "Muse_Helm.exe"
    Copy-Item -Path $WindowsExe -Destination $winDest -Force
    $winSha = (Get-FileHash -Path $winDest -Algorithm SHA256).Hash.ToLowerInvariant()
    $winSize = (Get-Item -Path $winDest).Length
    $windowsBlock = [ordered]@{
        version   = $winVersion
        fileName  = "Muse_Helm.exe"
        assetName = "Muse_Helm.exe"
        sha256    = $winSha
        sizeBytes = [int64]$winSize
        url       = "https://github.com/$Repo/releases/download/$Tag/Muse_Helm.exe"
        mirrors   = @()
    }
    $uploadFiles.Add($winDest)
} elseif ($null -ne $prevObj -and $null -ne $prevObj.windows) {
    $windowsBlock = $prevObj.windows
}

$androidBlock = $null
if (-not $WindowsOnly) {
    $androidManifestSrc = Join-Path $AndroidDistDir "android-update.json"
    $androidApkSrc = Join-Path $AndroidDistDir "Muse_Helm-android.apk"
    if (-not (Test-Path $androidManifestSrc) -or -not (Test-Path $androidApkSrc)) {
        throw "Android release artifacts missing in $AndroidDistDir (run '.\gradlew.bat :app:releaseArtifacts' in android/ first)"
    }
    $apkMagic = Get-FileMagicHex -Path $androidApkSrc -Count 4
    if ($apkMagic -ne "504b0304") {
        throw "Invalid APK archive header: $androidApkSrc"
    }
    $andMeta = Get-Content -Path $androidManifestSrc -Raw -Encoding UTF8 | ConvertFrom-Json
    $apkDest = Join-Path $OutDir "Muse_Helm-android.apk"
    $andManifestDest = Join-Path $OutDir "android-update.json"
    Copy-Item -Path $androidApkSrc -Destination $apkDest -Force
    Copy-Item -Path $androidManifestSrc -Destination $andManifestDest -Force

    $apkSha = (Get-FileHash -Path $apkDest -Algorithm SHA256).Hash.ToLowerInvariant()
    $apkSize = (Get-Item -Path $apkDest).Length
    if ($apkSha -ne "$($andMeta.sha256)".ToLowerInvariant() -or $apkSize -ne [int64]$andMeta.sizeBytes) {
        throw "android-update.json hash/size does not match Muse_Helm-android.apk"
    }

    $androidBlock = [ordered]@{
        versionCode             = [int64]$andMeta.versionCode
        versionName             = "$($andMeta.versionName)".Trim()
        fileName                = "Muse_Helm-android.apk"
        assetName               = "Muse_Helm-android.apk"
        sha256                  = $apkSha
        sizeBytes               = [int64]$apkSize
        minSdk                  = [int]$andMeta.minSdk
        minSupportedVersionCode = 0
        url                     = "https://github.com/$Repo/releases/download/$Tag/Muse_Helm-android.apk"
        mirrors                 = @()
    }
    $uploadFiles.Add($apkDest)
    $uploadFiles.Add($andManifestDest)
} elseif ($null -ne $prevObj -and $null -ne $prevObj.android) {
    $androidBlock = $prevObj.android
}

$manifest = [ordered]@{
    schemaVersion   = 1
    releaseVersion  = $releaseVersion
    publishedAt     = (Get-Date).ToString("yyyy-MM-dd")
    protocolVersion = 2
    changelog       = @($Changelog)
    windows         = $windowsBlock
    android         = $androidBlock
}

$manifestPath = Join-Path $OutDir "release-manifest.json"
$manifestJson = ($manifest | ConvertTo-Json -Depth 6) + "`n"
Write-Utf8NoBom -Path $manifestPath -Text $manifestJson
$uploadFiles.Add($manifestPath)

Write-Host "[Muse_Helm] Release bundle staged in: $OutDir" -ForegroundColor Green
Write-Host "  Tag      : $Tag"
if ($null -ne $windowsBlock) {
    Write-Host "  Windows  : V$($windowsBlock.version) ($($windowsBlock.sizeBytes) B) sha256=$($windowsBlock.sha256)"
}
if ($null -ne $androidBlock) {
    Write-Host "  Android  : V$($androidBlock.versionName) (code $($androidBlock.versionCode), $($androidBlock.sizeBytes) B) sha256=$($androidBlock.sha256)"
}
Write-Host "  Manifest : $manifestPath"

if (-not [string]::IsNullOrWhiteSpace($DeployLocalDir)) {
    New-Item -ItemType Directory -Path $DeployLocalDir -Force | Out-Null
    foreach ($f in @("Muse_Helm.exe", "Muse_Helm-android.apk", "android-update.json")) {
        $src = Join-Path $OutDir $f
        if (Test-Path $src) {
            Copy-Item -Path $src -Destination (Join-Path $DeployLocalDir $f) -Force
        }
    }
    Write-Host "[Muse_Helm] Deployed local artifacts to: $DeployLocalDir" -ForegroundColor Cyan
}

if ($Publish) {
    $notes = if ($Changelog.Count -gt 0) {
        ($Changelog | ForEach-Object { "- $_" }) -join "`n"
    } else {
        "Muse Helm $Tag"
    }
    $argsList = @("release", "create", $Tag, "--repo", $Repo, "--title", "Muse Helm $Tag", "--notes", $notes)
    foreach ($item in $uploadFiles) {
        $argsList += $item
    }
    Write-Host "[Muse_Helm] Publishing GitHub Release $Tag..." -ForegroundColor Yellow
    & gh @argsList
    if ($LASTEXITCODE -ne 0) {
        throw "gh release create failed with exit code $LASTEXITCODE"
    }
    Write-Host "[Muse_Helm] Published GitHub Release $Tag successfully." -ForegroundColor Green
}
