[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('\A[a-zA-Z0-9][a-zA-Z0-9-]{0,38}/[a-zA-Z0-9][a-zA-Z0-9_.-]{0,99}\z')]
    [string]$Repository,
    [Parameter(Mandatory)]
    [ValidateLength(1, 400)]
    [string]$Notes,
    [switch]$Publish
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$pin = Join-Path $root '.gradle\onda-updates-repo.txt'
$lastCode = 27
if ((Test-Path -LiteralPath $pin) -and (Get-Content -LiteralPath $pin -Raw).Trim() -ne $Repository) {
    throw 'The target differs from the previous release. Existing installations still check the original repository.'
}
if ($Publish) {
    $target = "github.com/$Repository"
    $repo = gh repo view "https://$target" --json nameWithOwner,visibility,isEmpty,latestRelease | ConvertFrom-Json
    if ($LASTEXITCODE -ne 0 -or $repo.nameWithOwner -ne $Repository -or $repo.visibility -ne 'PUBLIC' -or $repo.isEmpty) {
        throw 'Check the GitHub account and repository. Use a public repository initialized with a README.'
    }
    if ($repo.latestRelease) {
        $previous = gh release download --repo $target --pattern version.json --output - | ConvertFrom-Json
        if ($LASTEXITCODE -ne 0 -or !$previous.versionCode) { throw 'Cannot verify the last Onda release.' }
        $lastCode = [Math]::Max($lastCode, [int]$previous.versionCode)
    }
}

$originalSdk = $env:ANDROID_HOME
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME = "$env:USERPROFILE\AppData\Local\Android\Sdk" }
$tools = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0'
Push-Location -LiteralPath $root
try {
    & .\gradlew.bat :app:testDebugUnitTest :app:assembleRelease "-PondaUpdatesRepo=$Repository"
    if ($LASTEXITCODE -ne 0) { throw 'Onda tests or build failed.' }
} finally {
    Pop-Location
    $env:ANDROID_HOME = $originalSdk
}

$apk = Join-Path $root 'app\build\outputs\apk\release\app-release.apk'
# Match the signing certificate installed by Onda 1.5.11, even if the build machine changes.
$signer = '35e11a4648edb69edaf094f58d559129ab2d309960266b695cd26ea50568a6bb'
$certs = & "$tools\apksigner.bat" verify --print-certs $apk
$digests = @($certs -match 'certificate SHA-256 digest:')
if ($LASTEXITCODE -ne 0 -or $digests.Count -ne 1 -or $digests[0] -ne "Signer #1 certificate SHA-256 digest: $signer") {
    throw 'Signing certificate mismatch. Restore the original Onda signing key.'
}
$info = & "$tools\aapt.exe" dump badging $apk
if ($LASTEXITCODE -ne 0 -or $info -match '^application-debuggable' -or
    !($info -match '^leanback-launchable-activity:') -or !($info -match '^launchable-activity:') -or
    $info[0] -notmatch "^package: name='com\.ondalive\.app' versionCode='(\d+)' versionName='(\d+\.\d+\.\d+)'") {
    throw 'Expected an Onda release APK for phones and TVs.'
}
$code = [int]$Matches[1]
$name = $Matches[2]
if ($code -le $lastCode) {
    throw 'Increase versionCode in app/build.gradle.kts before publishing.'
}

$out = Join-Path $root "build\android-update\$code"
New-Item -ItemType Directory -Force -Path $out | Out-Null
Copy-Item -LiteralPath $apk -Destination "$out\Onda.apk"
$json = [ordered]@{
    versionCode = $code
    versionName = $name
    sha256 = (Get-FileHash -LiteralPath "$out\Onda.apk" -Algorithm SHA256).Hash.ToLowerInvariant()
    sizeBytes = (Get-Item -LiteralPath "$out\Onda.apk").Length
    notes = $Notes
} | ConvertTo-Json
[System.IO.File]::WriteAllText("$out\version.json", $json)
Write-Output "Prepared Onda $name for $Repository in $out"
if ($Publish) {
    gh release create "v$name" "$out\Onda.apk" "$out\version.json" --repo $target --latest --title "Onda $name" "--notes=$Notes"
    if ($LASTEXITCODE -ne 0) { throw 'GitHub publishing failed. Check the release before retrying.' }
    Set-Content -LiteralPath $pin -Value $Repository -Encoding ascii
}
