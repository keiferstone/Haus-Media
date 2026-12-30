# Run with PowerShell 7 on Windows. The password is protected by the current Windows account.
param([string]$SigningDirectory = "$HOME/.haus-media-signing", [string]$Bundletool)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
$gradle = (Get-Command gradle.bat -ErrorAction SilentlyContinue).Source
if (!$gradle) { $gradle = (Get-ChildItem ~/.gradle/wrapper/dists/gradle-8.13-bin/*/gradle-8.13/bin/gradle.bat | Select-Object -First 1).FullName }
if (!$gradle) { throw 'Install Gradle 8.13.' }
if (!(Test-Path "$env:JAVA_HOME/bin/java.exe")) { throw 'Set JAVA_HOME to the JDK directory.' }
$env:HAUS_UPLOAD_STORE = (Resolve-Path (Join-Path $SigningDirectory 'upload.p12')).Path
$secret = (Get-Content (Join-Path $SigningDirectory 'upload.dpapi') -Raw).Trim() | ConvertTo-SecureString
try {
    $env:HAUS_UPLOAD_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
    & $gradle -p android --no-daemon bundleRelease lintRelease
    if ($LASTEXITCODE) { throw 'Release build or lint failed.' }
} finally {
    Remove-Item Env:HAUS_UPLOAD_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:HAUS_UPLOAD_STORE -ErrorAction SilentlyContinue
}
$aab = Get-Item android/build/outputs/bundle/release/HausMedia-release.aab
& "$env:JAVA_HOME/bin/jarsigner.exe" -verify $aab.FullName
if ($LASTEXITCODE) { throw 'Signature verification failed.' }
if ($Bundletool) {
    & "$env:JAVA_HOME/bin/java.exe" -jar $Bundletool validate "--bundle=$($aab.FullName)"
    if ($LASTEXITCODE) { throw 'Bundle validation failed.' }
}
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item $aab.FullName dist/HausMedia-release.aab
Get-FileHash dist/HausMedia-release.aab
