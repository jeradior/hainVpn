"""PyInstaller 진입점 및 `python run.py` 실행용"""
from hainvpn.app import main

if __name__ == "__main__":
    raise SystemExit(main())
