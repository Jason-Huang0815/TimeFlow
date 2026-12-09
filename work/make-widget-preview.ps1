param([string]$Out = "work\android-src\res\drawable-nodpi\widget_preview.png")

Add-Type -AssemblyName System.Drawing

function New-RoundedPath([float]$x, [float]$y, [float]$w, [float]$h, [float]$r) {
    $p = New-Object System.Drawing.Drawing2D.GraphicsPath
    $d = $r * 2
    $p.AddArc($x, $y, $d, $d, 180, 90)
    $p.AddArc($x + $w - $d, $y, $d, $d, 270, 90)
    $p.AddArc($x + $w - $d, $y + $h - $d, $d, $d, 0, 90)
    $p.AddArc($x, $y + $h - $d, $d, $d, 90, 90)
    $p.CloseFigure()
    return $p
}

# 2x scale of a 360x180dp card (4x2 cells)
$W = 720; $H = 360
$bmp = New-Object System.Drawing.Bitmap($W, $H)
$bmp.SetResolution(192, 192)
$g = [System.Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = [System.Drawing.Drawing2D.SmoothingMode]::AntiAlias
$g.TextRenderingHint = [System.Drawing.Text.TextRenderingHint]::AntiAlias
$g.InterpolationMode = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
$g.Clear([System.Drawing.Color]::Transparent)

$card = New-RoundedPath 1 1 ($W - 2) ($H - 2) 52
$rect = New-Object System.Drawing.Rectangle(0, 0, $W, $H)
$grad = New-Object System.Drawing.Drawing2D.LinearGradientBrush(
    $rect,
    [System.Drawing.ColorTranslator]::FromHtml("#FFFAF1"),
    [System.Drawing.ColorTranslator]::FromHtml("#F6DFC8"),
    55.0)
$g.FillPath($grad, $card)
$border = New-Object System.Drawing.Pen([System.Drawing.ColorTranslator]::FromHtml("#FFFDF9"), 2)
$g.DrawPath($border, $card)

$fBrand  = New-Object System.Drawing.Font("Microsoft YaHei", 24, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$fChip   = New-Object System.Drawing.Font("Microsoft YaHei", 22, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$fTitle  = New-Object System.Drawing.Font("Microsoft YaHei", 36, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)
$fSmall  = New-Object System.Drawing.Font("Microsoft YaHei", 24, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$fNote   = New-Object System.Drawing.Font("Microsoft YaHei", 22, [System.Drawing.FontStyle]::Regular, [System.Drawing.GraphicsUnit]::Pixel)
$fButton = New-Object System.Drawing.Font("Microsoft YaHei", 26, [System.Drawing.FontStyle]::Bold, [System.Drawing.GraphicsUnit]::Pixel)

$cMuted = [System.Drawing.ColorTranslator]::FromHtml("#8D7F72")
$cSage  = [System.Drawing.ColorTranslator]::FromHtml("#5B7F67")
$cInk   = [System.Drawing.ColorTranslator]::FromHtml("#332820")
$bMuted = New-Object System.Drawing.SolidBrush($cMuted)
$bSage  = New-Object System.Drawing.SolidBrush($cSage)
$bInk   = New-Object System.Drawing.SolidBrush($cInk)
$bWhite = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::White)

# brand
$g.DrawString("◷ 顺时", $fBrand, $bMuted, 32, 18)

# status chip (right aligned)
$chipText = "下一项"
$chipSize = $g.MeasureString($chipText, $fChip)
$chipW = $chipSize.Width + 40
$chipH = 34
$chipX = $W - 32 - $chipW
$chip = New-RoundedPath $chipX 20 $chipW $chipH 17
$bChip = New-Object System.Drawing.SolidBrush([System.Drawing.Color]::FromArgb(191, 255, 255, 255))
$g.FillPath($bChip, $chip)
$g.DrawString($chipText, $fChip, $bSage, ($chipX + 20), 21)

# title (vertically centred in the flexible region)
$title = "整理明天面试要带的材料"
$box = New-Object System.Drawing.RectangleF(32, 62, ($W - 64), 112)
$sf = New-Object System.Drawing.StringFormat
$sf.Alignment = [System.Drawing.StringAlignment]::Near
$sf.LineAlignment = [System.Drawing.StringAlignment]::Center
$sf.Trimming = [System.Drawing.StringTrimming]::EllipsisWord
$g.DrawString($title, $fTitle, $bInk, $box, $sf)

# time / note
$g.DrawString("09:30-10:20", $fSmall, $bMuted, 32, 178)
$g.DrawString("带上学生证 · 出门前检查雨伞", $fNote, $bMuted, 32, 212)

# bottom row
$g.DrawString("待办 3 项", $fNote, $bMuted, 32, 300)
$btn = New-RoundedPath 544 278 144 60 30
$bBtn = New-Object System.Drawing.SolidBrush([System.Drawing.ColorTranslator]::FromHtml("#C67248"))
$g.FillPath($bBtn, $btn)
$btnSize = $g.MeasureString("完成", $fButton)
$g.DrawString("完成", $fButton, $bWhite, (544 + (144 - $btnSize.Width) / 2), (278 + (60 - $btnSize.Height) / 2) + 1)

$dir = Split-Path -Parent $Out
if (-not (Test-Path $dir)) { New-Item -ItemType Directory -Path $dir -Force | Out-Null }
$full = [System.IO.Path]::GetFullPath((Join-Path (Get-Location) $Out))
$bmp.Save($full, [System.Drawing.Imaging.ImageFormat]::Png)
$g.Dispose(); $bmp.Dispose()
"SAVED $full ($((Get-Item $full).Length) bytes)"
