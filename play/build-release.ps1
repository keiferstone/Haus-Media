# Run with PowerShell 7 on Windows. The password is protected by the current Windows account.
param([string]$SigningDirectory = "$HOME/.haus-media-signing", [string]$Bundletool)
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
if (Test-Path "$env:JAVA_HOME" -PathType Leaf) { $env:JAVA_HOME = Split-Path (Split-Path $env:JAVA_HOME) }
if (!(Test-Path "$env:JAVA_HOME/bin/java.exe")) { throw 'Set JAVA_HOME to the JDK directory.' }
$env:HAUS_UPLOAD_STORE = (Resolve-Path (Join-Path $SigningDirectory 'upload.p12')).Path
$secret = (Get-Content (Join-Path $SigningDirectory 'upload.dpapi') -Raw).Trim() | ConvertTo-SecureString
try {
    $env:HAUS_UPLOAD_PASSWORD = [Net.NetworkCredential]::new('', $secret).Password
    & ./android/gradlew.bat -p android --no-daemon bundleRelease lintRelease
    if ($LASTEXITCODE) { throw 'Release build or lint failed.' }
} finally {
    Remove-Item Env:HAUS_UPLOAD_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:HAUS_UPLOAD_STORE -ErrorAction SilentlyContinue
}
$aab = Get-Item android/app/build/outputs/bundle/release/app-release.aab
& "$env:JAVA_HOME/bin/jarsigner.exe" -verify $aab.FullName
if ($LASTEXITCODE) { throw 'Signature verification failed.' }
if ($Bundletool) {
    & "$env:JAVA_HOME/bin/java.exe" -jar $Bundletool validate "--bundle=$($aab.FullName)"
    if ($LASTEXITCODE) { throw 'Bundle validation failed.' }
}
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item $aab.FullName dist/HausMedia-release.aab
Get-FileHash dist/HausMedia-release.aab
