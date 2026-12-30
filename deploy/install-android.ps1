param([Parameter(Mandatory=$true)][ValidatePattern('^[a-zA-Z0-9.:_-]+$')][string]$Device)
$ErrorActionPreference='Stop'
$adb="$HOME/AppData/Local/Android/Sdk/platform-tools/adb.exe"
$apk=Join-Path (Split-Path $PSScriptRoot) 'dist/Haus.apk'
function Invoke-DeviceCommand {
    & $adb -s $Device @args
    if ($LASTEXITCODE) { throw "Android command failed on $Device" }
}
$model=Invoke-DeviceCommand shell getprop ro.product.model
$api=Invoke-DeviceCommand shell getprop ro.build.version.sdk
Write-Output "Installing on $model (API $api)"
if ([int]$api -lt 26) { throw 'Requires Android 8 or newer' }
Invoke-DeviceCommand install -r $apk
$version=Invoke-DeviceCommand shell dumpsys package com.keiferstone.hausmedia.debug | Select-String 'versionName=|versionCode='
$version | ForEach-Object Line
if (!($version -match 'versionName=1\.0\.0')) { throw 'Could not verify installation' }
Invoke-DeviceCommand shell am start -W -n com.keiferstone.hausmedia.debug/haus.media.Main
