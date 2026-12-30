param([switch]$Offline)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
if (!(Test-Path "$env:JAVA_HOME/bin/java.exe")) {
    if (Test-Path "$env:JAVA_HOME" -PathType Leaf) {
        $env:JAVA_HOME = Split-Path (Split-Path $env:JAVA_HOME)
    } else { throw 'Set JAVA_HOME to your JDK directory.' }
}
if (!$env:ANDROID_HOME) { $env:ANDROID_HOME="$HOME/AppData/Local/Android/Sdk" }
$gradle = (Get-Command gradle.bat -ErrorAction SilentlyContinue).Source
if (!$gradle) {
    $gradle = (Get-ChildItem ~/.gradle/wrapper/dists/gradle-8.13-bin/*/gradle-8.13/bin/gradle.bat | Select-Object -First 1).FullName
}
if (!$gradle) { throw 'Install Gradle 8.13 or open android in Android Studio.' }
$options = @('-p','android','assembleDebug')
if ($Offline) { $options += '--offline' }
& $gradle @options
if ($LASTEXITCODE) { throw 'Android build failed' }
$apk = Get-ChildItem android/build/outputs/apk/debug/*.apk | Select-Object -First 1
& "$env:JAVA_HOME/bin/java.exe" -jar "$env:ANDROID_HOME/build-tools/35.0.0/lib/apksigner.jar" verify --verbose $apk.FullName
if ($LASTEXITCODE) { throw 'APK verification failed' }
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item $apk.FullName dist/Haus.apk -Force
