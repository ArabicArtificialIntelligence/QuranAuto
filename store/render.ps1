# Renders store artwork from store/src/*.html|svg to PNG with headless Chrome.
# Usage: .\store\render.ps1 <source file> <output.png> <width> <height>
param([string]$Src, [string]$Out, [int]$W, [int]$H, [string]$Query = "")
$chrome = "C:\Program Files\Google\Chrome\Application\chrome.exe"
$srcPath = (Resolve-Path $Src).Path
$outPath = if ([IO.Path]::IsPathRooted($Out)) { $Out } else { Join-Path (Get-Location).Path $Out }
$profile = Join-Path $env:TEMP "quranauto-render-profile"
& $chrome --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 --virtual-time-budget=8000 `
    --user-data-dir="$profile" --default-background-color=00000000 `
    --window-size="$W,$H" --screenshot="$outPath" ("file:///" + $srcPath.Replace('\','/') + $Query) 2>$null | Out-Null
Get-Item $outPath | Select-Object Name, Length
