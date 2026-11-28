$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

New-Item -ItemType Directory -Force -Path "$root\build\pyinstaller" | Out-Null
$icoPath = "$root\build\rear_status.ico"

Write-Host "== Generating icon..."
@'
from PIL import Image, ImageDraw
import sys

out = sys.argv[1]
img = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
d = ImageDraw.Draw(img)
d.rounded_rectangle((12, 12, 244, 244), radius=56, fill=(16, 16, 21, 255))
d.ellipse((44, 44, 212, 212), outline=(61, 220, 132, 255), width=20)
d.ellipse((96, 96, 160, 160), fill=(61, 220, 132, 255))
img.save(out, format="ICO", sizes=[(256, 256), (64, 64), (32, 32), (16, 16)])
print("Icon saved:", out)
'@ | python - $icoPath

Write-Host "== Building RearStatusDaemon.exe via PyInstaller..."
python -m PyInstaller `
    --noconfirm `
    --clean `
    --onefile `
    --windowed `
    --name RearStatusDaemon `
    --icon $icoPath `
    --paths "$root\tools" `
    --hidden-import statusd `
    --hidden-import pc_metrics `
    --hidden-import pystray._win32 `
    --distpath "$root\build" `
    --workpath "$root\build\pyinstaller\work" `
    --specpath "$root\build\pyinstaller" `
    "$root\tools\tray_app.py"

Write-Host "== Done: $root\build\RearStatusDaemon.exe"
Get-Item "$root\build\RearStatusDaemon.exe" | Select-Object Name, Length, LastWriteTime
