# Draws Hew7 TV's graphics from its logo (Hew7's seven-band sunrise, inside a TV screen):
#   ../app/src/main/res/drawable-xhdpi/banner.png (the Android TV banner, 320x180 dp at xhdpi),
#   icon-512.png, tv-banner-1280x720.png and feature-1024x500.png (for app stores).
#   powershell -ExecutionPolicy Bypass -File make-store-art.ps1
param([string]$Font = "$PSScriptRoot\..\app\src\main\res\font\nunito.ttf", [string]$Out = "$PSScriptRoot")
Add-Type -AssemblyName System.Drawing
New-Item -ItemType Directory -Force $Out | Out-Null
$colors = '#FF4D4D', '#FF9F43', '#FECA57', '#1DD1A1', '#48DBFB', '#54A0FF', '#A55EEA'
$pfc = New-Object System.Drawing.Text.PrivateFontCollection
$pfc.AddFontFile((Resolve-Path $Font).Path)

function Round-Rect([float]$x, [float]$y, [float]$w, [float]$h, [float]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $p.AddArc($x, $y, 2 * $r, 2 * $r, 180, 90); $p.AddArc($x + $w - 2 * $r, $y, 2 * $r, 2 * $r, 270, 90)
    $p.AddArc($x + $w - 2 * $r, $y + $h - 2 * $r, 2 * $r, 2 * $r, 0, 90); $p.AddArc($x, $y + $h - 2 * $r, 2 * $r, 2 * $r, 90, 90)
    $p.CloseFigure(); return $p
}

# Logo centred on (cx, cy) = the middle of the screen; s = scale (1 = 208 px wide).
function Draw-Logo($g, [float]$cx, [float]$cy, [float]$s) {
    $w = 208 * $s; $h = 140 * $s
    $white = New-Object System.Drawing.Pen([System.Drawing.Color]::White, [float](9 * $s))
    $white.StartCap = 'Round'; $white.EndCap = 'Round'; $white.LineJoin = 'Round'
    $g.DrawPath($white, (Round-Rect ($cx - $w / 2) ($cy - $h / 2) $w $h (20 * $s)))
    # Stand
    $g.DrawLine($white, $cx - 40 * $s, $cy + $h / 2 + 22 * $s, $cx + 40 * $s, $cy + $h / 2 + 22 * $s)
    # Sunrise inside the screen
    $hy = $cy + 34 * $s; $r0 = 66 * $s; $step = 8.4 * $s
    for ($i = 0; $i -lt 7; $i++) {
        $r = $r0 - $i * $step
        $pen = New-Object System.Drawing.Pen([System.Drawing.ColorTranslator]::FromHtml($colors[$i]), [float](5.6 * $s))
        $pen.StartCap = 'Round'; $pen.EndCap = 'Round'
        $g.DrawArc($pen, $cx - $r, $hy - $r, 2 * $r, 2 * $r, 180, 180)
        $pen.Dispose()
    }
    $g.FillPath([System.Drawing.Brushes]::White, (Round-Rect ($cx - 74 * $s) ($hy + 4 * $s) (148 * $s) (7 * $s) (3.5 * $s)))
    $white.Dispose()
}

function New-Canvas([int]$w, [int]$h) {
    $bmp = New-Object System.Drawing.Bitmap($w, $h, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'; $g.TextRenderingHint = 'AntiAliasGridFit'
    # The same dusk gradient as Hew7's artwork.
    $brush = New-Object System.Drawing.Drawing2D.LinearGradientBrush((New-Object System.Drawing.Rectangle 0, 0, $w, $h), [System.Drawing.Color]::FromArgb(255, 30, 32, 42), [System.Drawing.Color]::FromArgb(255, 12, 13, 18), 90)
    $g.FillRectangle($brush, 0, 0, $w, $h)
    return @($bmp, $g)
}

function Draw-Word($g, [string]$text, [float]$x, [float]$y, [float]$px, [int]$alpha = 255, [string]$style = 'Bold') {
    $font = New-Object System.Drawing.Font($pfc.Families[0], $px, [System.Drawing.FontStyle]::$style, [System.Drawing.GraphicsUnit]::Pixel)
    $fmt = New-Object System.Drawing.StringFormat; $fmt.LineAlignment = 'Center'
    $b = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb($alpha, 255, 255, 255))
    $g.DrawString($text, $font, $b, $x, $y, $fmt)
}

function Save($bmp, $g, [string]$path) { $g.Dispose(); $bmp.Save($path, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose() }

$bmp, $g = New-Canvas 512 512
Draw-Logo $g 256 236 1.8
Save $bmp $g "$Out\icon-512.png"

# Banner: logo on the left, "Hew7 TV" on the right. Drawn at 1280x720, and at 640x360 for the app.
foreach ($size in @(@(1280, "$Out\tv-banner-1280x720.png"), @(640, "$PSScriptRoot\..\app\src\main\res\drawable-xhdpi\banner.png"))) {
    $k = $size[0] / 1280
    $bmp, $g = New-Canvas ([int](1280 * $k)) ([int](720 * $k))
    Draw-Logo $g (285 * $k) (340 * $k) (1.6 * $k)
    Draw-Word $g "Hew7 TV" (515 * $k) (352 * $k) (132 * $k)
    New-Item -ItemType Directory -Force (Split-Path $size[1]) | Out-Null
    Save $bmp $g $size[1]
}

$bmp, $g = New-Canvas 1024 500
Draw-Logo $g 230 240 1.35
Draw-Word $g "Hew7 TV" 430 215 112
Draw-Word $g "Live TV, guide, movies and series" 438 305 34 200 'Regular'
Save $bmp $g "$Out\feature-1024x500.png"

Get-ChildItem $Out -Filter *.png | ForEach-Object { "$($_.Name)" }
