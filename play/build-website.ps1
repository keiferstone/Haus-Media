# Build the public website separately from private release files. Run under pwsh.
$ErrorActionPreference='Stop'
Set-Location (Split-Path $PSScriptRoot)
$web='dist/website'
$srv=Join-Path '.build' ([guid]::NewGuid().ToString())
New-Item -ItemType Directory -Force $web,$srv | Out-Null
Copy-Item play/index.html $web
$policy=[Net.WebUtility]::HtmlEncode((Get-Content android/src/main/assets/privacy.txt -Raw))
$head=(Get-Content play/index.html -Raw).Split('<h1>')[0].Replace('Server setup','Privacy policy')
"$head<main style='white-space:pre-wrap'>$policy</main></html>" | Set-Content "$web/privacy.html"
$old=@($env:GOOS,$env:GOARCH,$env:CGO_ENABLED)
try {
$env:CGO_ENABLED='0'; $env:GOOS='linux'
foreach($arch in 'amd64','arm64'){$env:GOARCH=$arch; go build -trimpath -buildvcs=false -o "$srv/haus-$arch" ./server; if($LASTEXITCODE){throw 'Server build error'}}
} finally {
    $env:GOOS,$env:GOARCH,$env:CGO_ENABLED=$old
}
Copy-Item deploy/haus-media.service.example $srv
Get-ChildItem $srv -File | ForEach-Object {"$((Get-FileHash $_).Hash.ToLower())  $($_.Name)"} | Set-Content "$srv/SHA256SUMS" -Encoding ascii
Compress-Archive "$srv/*" "$web/haus-ubuntu.zip" -Force
"$((Get-FileHash "$web/haus-ubuntu.zip").Hash.ToLower())  haus-ubuntu.zip" | Set-Content "$web/SHA256SUMS" -Encoding ascii
