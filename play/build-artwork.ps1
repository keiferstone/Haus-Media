# Run with pwsh -STA on Windows. Use the Android foreground as the master for all exports.
using namespace System.Windows
using namespace System.Windows.Media
using namespace System.Windows.Media.Imaging
$ErrorActionPreference = 'Stop'
Set-Location (Split-Path $PSScriptRoot)
$vector = [xml](Get-Content android/app/src/main/res/drawable/haus_fold.xml -Raw)
$navy = '#0B1320'
$cloud = '#E8EFF7'
$ice = '#A9CDEE'

function Draw-Fold([double]$x, [double]$y, [double]$size) {
    $canvas.PushTransform([TranslateTransform]::new($x,$y))
    $canvas.PushTransform([ScaleTransform]::new($size/48,$size/48))
    $canvas.PushTransform([TranslateTransform]::new(-30,-30))
    foreach ($path in $vector.vector.group.path) {
        $canvas.DrawGeometry([Brush]$path.fillColor,$null,[Geometry]::Parse($path.pathData))
    }
    1..3 | ForEach-Object { $canvas.Pop() }
}

function Draw-Caption($text,$size,$x,$y,$color,$face) {
    $label = [FormattedText]::new($text,[Globalization.CultureInfo]::InvariantCulture,
        [FlowDirection]::LeftToRight,[Typeface]::new($face),$size,[Brush]$color,1.0)
    $canvas.DrawText($label,[Point]::new($x,$y))
}

function Export-Artwork($width,$height) {
    $visual = [DrawingVisual]::new()
    $canvas = $visual.RenderOpen()
    $canvas.DrawRectangle([Brush]$navy,$null,[Rect]::new(0,0,$width,$height))
    switch ($width) {
        512 { Draw-Fold 80 (80 + [double]$vector.vector.group.translateY * 352 / 48) 352 }
        1024 {
            # Nested mountain ridges echo the fold in the roof.
            $canvas.PushClip([RectangleGeometry]::new([Rect]::new(0,0,$width,$height)))
            for ($i=0; $i -lt 24; $i++) {
                $canvas.PushTransform([TranslateTransform]::new(0,18*$i))
                $pen = [Pen]::new([Brush]'#7CA9D1',2.5)
                $canvas.PushOpacity(0.18+0.022*$i)
                $canvas.DrawGeometry($null,$pen,[Geometry]::Parse('M290,520 L626,184 705,263 958,10 1100,152'))
                $canvas.Pop()
                $canvas.Pop()
            }
            $canvas.Pop()
            Draw-Fold 66 95 116
            Draw-Caption 'Haus Media' 68 61 222 $cloud 'Segoe UI Bold'
            Draw-Caption 'Your library, from phone to TV' 28 65 323 $ice 'Segoe UI'
        }
        default {
            $canvas.PushTransform([ScaleTransform]::new($width/1280,$width/1280))
            Draw-Fold 104 225 270
            Draw-Caption 'Haus Media' 134 440 265 $cloud 'Segoe UI Bold'
            $canvas.Pop()
        }
    }
    $canvas.Close()
    $target = [RenderTargetBitmap]::new($width,$height,96,96,[PixelFormats]::Pbgra32)
    $target.Render($visual)
    $encoder = [PngBitmapEncoder]::new()
    $encoder.Frames.Add([BitmapFrame]::Create($target))
    $stream = [IO.File]::Create((Join-Path $PWD "play/artwork/$width.png"))
    try { $encoder.Save($stream) } finally { $stream.Dispose() }
}

Add-Type -AssemblyName PresentationCore
Export-Artwork 512 512
Export-Artwork 1024 500
Export-Artwork 1280 720
Export-Artwork 320 180
Copy-Item play/artwork/320.png android/app/src/main/res/drawable-xhdpi/play_banner.png
