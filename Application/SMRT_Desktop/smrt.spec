# PyInstaller build recipe:  pyinstaller smrt.spec --noconfirm --clean
from PyInstaller.utils.hooks import collect_all

datas = [("templates", "templates"), ("static", "static"), ("schema.sql", ".")]
binaries, hiddenimports = [], []
for pkg in ("psycopg", "psycopg_binary", "psycopg_pool"):
    d, b, h = collect_all(pkg)
    datas += d; binaries += b; hiddenimports += h

a = Analysis(
    ["main.py"],
    datas=datas,
    binaries=binaries,
    hiddenimports=hiddenimports,
    # The optional "Ask AI" OCR feature (PaddleOCR) is far too large to ship;
    # in the exe that button shows its normal "not installed" message.
    excludes=["paddleocr", "paddle", "paddlepaddle", "cv2", "numpy",
              "tkinter", "matplotlib", "scipy", "pandas"],
)
pyz = PYZ(a.pure)
exe = EXE(
    pyz, a.scripts, [],
    exclude_binaries=True,
    name="SMRTFleetInspection",
    icon="app.ico",
    console=False,          # no black console window
    upx=False,
)
coll = COLLECT(exe, a.binaries, a.datas, name="SMRTFleetInspection", upx=False)
