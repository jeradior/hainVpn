# 로컬 빌드: PowerShell 에서 client-python 폴더로 이동 후 .\build.ps1
$ErrorActionPreference = "Stop"
python -m pip install -r requirements-build.txt
python tools/make_ico.py build/hainvpn.ico
python -m PyInstaller --noconfirm --clean --onefile --noconsole --uac-admin `
  --name HainVpnPy --icon build/hainvpn.ico `
  --hidden-import pystray._win32 `
  run.py
Write-Host "완료: dist\HainVpnPy.exe"
