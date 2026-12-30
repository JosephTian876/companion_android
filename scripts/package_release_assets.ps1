<#
.SYNOPSIS
    Build (optional) and package signed releaseLite assets with SHA256SUMS.txt and R8 mapping.txt.
.DESCRIPTION
    Packages a locally signed releaseLite APK for JosephTian876/companion_android without storing
    any signing secrets in the repository. Enforces the <= 5.80 MiB (6,081,740 bytes) APK size
    gate and verifies okhttp3/internal/publicsuffix/NOTICE is present inside the APK.
.EXAMPLE
    .\scripts\package_release_assets.ps1
.EXAMPLE
    .\scripts\package_release_assets.ps1 -SkipBuild -OutputDir releases\v1.2.0
#>
[CmdletBinding()]
param(
    [string]$Version = "",
    [string]$OutputDir = "",
    [switch]$SkipBuild,
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$gradleFile = Join-Path $repoRoot "app\build.gradle.kts"
if (-not (Test-Path -LiteralPath $gradleFile)) {
    throw "Cannot locate app/build.gradle.kts under $repoRoot"
}

$gradleText = Get-Content -LiteralPath $gradleFile -Raw -Encoding UTF8
$verMatch = [regex]::Match($gradleText, 'versionName\s*=\s*"([^"]+)"')
if (-not $verMatch.Success) {
    throw "Failed to parse versionName from app/build.gradle.kts"
}
$gradleVersion = $verMatch.Groups[1].Value.Trim()

$resolvedVersion = if ($Version.Trim()) { $Version.Trim().TrimStart("v") } else { $gradleVersion }
if ($resolvedVersion -ne $gradleVersion) {
    throw "Requested version '$resolvedVersion' does not match app/build.gradle.kts versionName '$gradleVersion'."
}

if (-not $SkipBuild) {
    $hasKeystoreProps = Test-Path -LiteralPath (Join-Path $repoRoot "keystore.properties")
    $hasEnvSecrets = (
        -not [string]::IsNullOrWhiteSpace($env:RELEASE_STORE_FILE) -and
        -not [string]::IsNullOrWhiteSpace($env:RELEASE_STORE_PASSWORD) -and
        -not [string]::IsNullOrWhiteSpace($env:RELEASE_KEY_ALIAS) -and
        -not [string]::IsNullOrWhiteSpace($env:RELEASE_KEY_PASSWORD)
    )
    if (-not $hasKeystoreProps -and -not $hasEnvSecrets) {
        throw (
            "Missing release signing config. Create untracked keystore.properties at repo root " +
            "or set RELEASE_STORE_FILE / RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD."
        )
    }

    $tasks = @()
    if (-not $SkipTests) {
        $tasks += ":app:testDebugUnitTest"
    }
    $tasks += ":app:lintVitalReleaseLite"
    $tasks += ":app:assembleReleaseLite"

    Write-Host "Running Gradle tasks: $($tasks -join ' ')"
    Push-Location $repoRoot
    try {
        & ".\gradlew.bat" @tasks "--no-daemon" "--stacktrace"
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

$apkSrc = Join-Path $repoRoot "app\build\outputs\apk\releaseLite\app-releaseLite.apk"
$mappingSrc = Join-Path $repoRoot "app\build\outputs\mapping\releaseLite\mapping.txt"

if (-not (Test-Path -LiteralPath $apkSrc)) {
    throw "Expected signed releaseLite APK at $apkSrc"
}
if (-not (Test-Path -LiteralPath $mappingSrc)) {
    throw "Expected R8 mapping file at $mappingSrc"
}

$maxBytes = 6081740
$actualBytes = (Get-Item -LiteralPath $apkSrc).Length
$actualMiB = [Math]::Round($actualBytes / 1048576.0, 2)
Write-Host ("ReleaseLite APK size: {0} bytes ({1:N2} MiB / limit 5.80 MiB)" -f $actualBytes, $actualMiB)
if ($actualBytes -gt $maxBytes) {
    throw "APK size gate failed: $actualBytes bytes exceeds 5.80 MiB ($maxBytes bytes)."
}

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apkSrc)
try {
    $hasNotice = $zip.Entries | Where-Object { $_.FullName -eq "okhttp3/internal/publicsuffix/NOTICE" } | Select-Object -First 1
    if (-not $hasNotice) {
        throw "APK compliance gate failed: missing okhttp3/internal/publicsuffix/NOTICE inside $apkSrc"
    }
    Write-Host "Verified okhttp3/internal/publicsuffix/NOTICE is present in APK."
} finally {
    $zip.Dispose()
}

$stageDir = if ($OutputDir.Trim()) {
    if ([System.IO.Path]::IsPathRooted($OutputDir)) { $OutputDir } else { Join-Path $repoRoot $OutputDir }
} else {
    Join-Path $repoRoot ("releases\v{0}" -f $resolvedVersion)
}

New-Item -ItemType Directory -Path $stageDir -Force | Out-Null

$apkName = "companion_android-{0}.apk" -f $resolvedVersion
$mappingName = "mapping-{0}-releaseLite.txt" -f $resolvedVersion
$apkDest = Join-Path $stageDir $apkName
$mappingDest = Join-Path $stageDir $mappingName
$sumsDest = Join-Path $stageDir "SHA256SUMS.txt"

Copy-Item -LiteralPath $apkSrc -Destination $apkDest -Force
Copy-Item -LiteralPath $mappingSrc -Destination $mappingDest -Force

$sha256 = (Get-FileHash -LiteralPath $apkDest -Algorithm SHA256).Hash.ToLowerInvariant()
$sumsLine = "{0}  {1}`n" -f $sha256, $apkName
[System.IO.File]::WriteAllText($sumsDest, $sumsLine, (New-Object System.Text.UTF8Encoding($false)))

$verifiedSha256 = (Get-FileHash -LiteralPath $apkDest -Algorithm SHA256).Hash.ToLowerInvariant()
if ($verifiedSha256 -ne $sha256) {
    throw "SHA-256 verification mismatch after staging."
}

Write-Host ""
Write-Host "Staged release assets successfully:"
Write-Host "  Directory : $stageDir"
Write-Host "  APK       : $apkDest"
Write-Host "  SHA256    : $sha256"
Write-Host "  Checksums : $sumsDest"
Write-Host "  R8 Map    : $mappingDest"
Write-Host ""
Write-Host "Next step (publish to GitHub Release v$resolvedVersion):"
Write-Host "  gh release create v$resolvedVersion `"$apkDest`" `"$sumsDest`" --title `"Companion Space v$resolvedVersion`" --generate-notes"
