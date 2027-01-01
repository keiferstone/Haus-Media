# Run with PowerShell 7. Only the generated dist/pages directory is public.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$out = Join-Path $root 'dist/pages'
$layout = Get-Content "$PSScriptRoot/layout.html" -Raw
$setup = (Get-Content "$PSScriptRoot/index.html" -Raw).TrimEnd()
$policy = (Get-Content "$root/android/app/src/main/assets/privacy.txt" -Raw).Trim() -split '\r?\n\r?\n'

# The app's text file uses blank lines between paragraphs. A section starts
# with its heading and first paragraph separated by a single newline.
$title, $date = $policy[0] -split '\r?\n', 2
if ($title -ne 'Haus Media privacy policy' -or $date -notlike 'Effective *' -or $policy.Count -lt 2) {
    throw 'Expected the privacy policy title, effective date and body.'
}
$privacy = @(
    '<p class="eyebrow">HAUS MEDIA</p><h1>Privacy policy</h1>'
    "<small>$([Net.WebUtility]::HtmlEncode($date))</small>"
    foreach ($block in $policy[1..($policy.Count - 1)]) {
        $parts = $block -split '\r?\n', 2
        if ($parts.Count -eq 2) {
            "<h2>$([Net.WebUtility]::HtmlEncode($parts[0]))</h2>"
        }
        "<p>$([Net.WebUtility]::HtmlEncode($parts[-1]))</p>"
    }
) -join "`n"

foreach ($asset in 'haus-ubuntu.zip', 'SHA256SUMS') {
    if (!$setup.Contains("https://github.com/keiferstone/Haus-Media/releases/latest/download/$asset")) {
        throw "Missing latest server release link for $asset"
    }
}
New-Item -ItemType Directory -Force $out | Out-Null
Copy-Item "$PSScriptRoot/artwork/512.png" "$out/icon.png"
$layout.Replace('{{title}}', 'Server setup').Replace('{{content}}', $setup) |
    Set-Content "$out/index.html" -NoNewline
$layout.Replace('{{title}}', 'Privacy policy').Replace('{{content}}', $privacy) |
    Set-Content "$out/privacy.html" -NoNewline
