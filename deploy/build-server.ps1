# Build the Ubuntu release files separately from the public site.
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$outputDir='dist/server'
$srv=Join-Path '.build' ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Force $outputDir,$srv | Out-Null
$old=@($env:GOOS,$env:GOARCH,$env:CGO_ENABLED)
try {
$env:CGO_ENABLED='0'; $env:GOOS='linux'
foreach($arch in 'amd64','arm64'){$env:GOARCH=$arch; go build -trimpath -buildvcs=false -o "$srv/haus-$arch" ./server; if($LASTEXITCODE){throw 'Server build error'}}
} finally {
    $env:GOOS,$env:GOARCH,$env:CGO_ENABLED=$old
}
$notices=Join-Path $srv 'THIRD-PARTY.txt'
foreach($module in @('github.com/hashicorp/mdns','github.com/miekg/dns','golang.org/x/crypto','golang.org/x/net','golang.org/x/sys')){
    $dir=go list -m -f '{{.Dir}}' $module
    if($LASTEXITCODE -or !$dir){throw "Cannot locate $module"}
    Add-Content $notices "$module`n"
    Get-Content -Raw (Join-Path $dir 'LICENSE') | Add-Content $notices
}
Copy-Item deploy/haus-media.service.example $srv
Get-ChildItem $srv -File | ForEach-Object {"$((Get-FileHash $_).Hash.ToLower())  $($_.Name)`n"} | Set-Content "$srv/SHA256SUMS" -Encoding ascii -NoNewline
Compress-Archive "$srv/*" "$outputDir/haus-ubuntu.zip" -Force
"$((Get-FileHash "$outputDir/haus-ubuntu.zip").Hash.ToLower())  haus-ubuntu.zip`n" | Set-Content "$outputDir/SHA256SUMS" -Encoding ascii -NoNewline
