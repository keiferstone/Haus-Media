param([switch]$Offline)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (!(Test-Path "$env:JAVA_HOME/bin/java.exe")) {
    if (Test-Path "$env:JAVA_HOME" -PathType Leaf) {
        $env:JAVA_HOME = Split-Path (Split-Path $env:JAVA_HOME)
    } else { throw 'Set JAVA_HOME to your JDK directory.' }
}
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME="$HOME/AppData/Local/Android/Sdk" }
$options = @('-p','android','assembleDebug')
if ($Offline) { $options += '--offline' }
& ./android/gradlew.bat @options
if ($LASTEXITCODE) { throw 'Android build failed' }
$apk = Get-Item android/app/build/outputs/apk/debug/app-debug.apk
& "$env:JAVA_HOME/bin/java.exe" -jar "$env:ANDROID_HOME/build-tools/36.0.0/lib/apksigner.jar" verify --verbose $apk.FullName
if ($LASTEXITCODE) { throw 'APK verification failed' }
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item $apk.FullName dist/Haus.apk -Force
