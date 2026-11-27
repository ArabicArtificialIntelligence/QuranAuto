# Creates the upload key (first run only) and builds the signed Play bundle.
# Run it yourself from the project root:  .\tools\make-release.ps1
# The password is typed here, stays on this computer, and is saved only in keystore.properties
# (git-ignored), which Gradle reads when signing.

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
Set-Location $root
$env:JAVA_HOME = 'F:\Program Files\Android\Android Studio\jbr'
$keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
$jks = Join-Path $root 'keys\quranauto-upload.jks'
$props = Join-Path $root 'keystore.properties'

if (-not (Test-Path $jks)) {
    Write-Host "Creating the upload key: keys\quranauto-upload.jks" -ForegroundColor Cyan
    do {
        $p1 = Read-Host 'Choose a password (at least 6 characters)' -AsSecureString
        $p2 = Read-Host 'Type it again' -AsSecureString
        $a = [Net.NetworkCredential]::new('', $p1).Password
        $b = [Net.NetworkCredential]::new('', $p2).Password
        if ($a -ne $b) { Write-Host "The passwords don't match. Try again." -ForegroundColor Yellow }
        elseif ($a.Length -lt 6) { Write-Host 'Too short. Try again.' -ForegroundColor Yellow }
    } until ($a -eq $b -and $a.Length -ge 6)

    New-Item -ItemType Directory -Force (Split-Path $jks) | Out-Null
    $env:QA_KS_PASS = $a
    & $keytool -genkeypair -keystore $jks -storetype PKCS12 -alias upload -keyalg RSA -keysize 2048 `
        -validity 10000 -dname 'CN=Quran Auto, O=AppTrek' -storepass:env QA_KS_PASS -keypass:env QA_KS_PASS
    Remove-Item Env:QA_KS_PASS
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed' }

    @(
        'storeFile=keys/quranauto-upload.jks'
        "storePassword=$a"
        'keyAlias=upload'
        "keyPassword=$a"
    ) | Set-Content -Encoding ascii $props
    Write-Host "Key created. Back up keys\quranauto-upload.jks and the password somewhere safe (not GitHub)." -ForegroundColor Green
} elseif (-not (Test-Path $props)) {
    throw 'keys\quranauto-upload.jks exists but keystore.properties is missing. Recreate keystore.properties (see docs/GOOGLE_PLAY.md).'
}

Write-Host 'Building the signed bundle…' -ForegroundColor Cyan
& .\gradlew.bat :app:bundleRelease
if ($LASTEXITCODE -ne 0) { throw 'Build failed' }
$aab = Join-Path $root 'app\build\outputs\bundle\release\app-release.aab'
Write-Host "Done: $aab" -ForegroundColor Green
