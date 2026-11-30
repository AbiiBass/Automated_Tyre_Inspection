"""
Desktop launcher for the SMRT Fleet Inspection app.

Starts the Flask app (app.py, unchanged) on a local port in a background
thread and shows it in its own native window (Microsoft Edge WebView2)
instead of a browser.

Run `python main.py` to test the desktop version before building the exe.
"""
import os
import sys
import time
import socket
import threading
import traceback

APP_NAME = "SMRT Fleet Inspection"
PREFERRED_PORT = 5000

# --- Logging (a windowed exe has no console, so write to a file) -----------
LOG_DIR = os.path.join(os.getenv("APPDATA") or os.path.expanduser("~"), "SMRTFleetInspection")
os.makedirs(LOG_DIR, exist_ok=True)
LOG_FILE = os.path.join(LOG_DIR, "app.log")
if getattr(sys, "frozen", False):
    _log = open(LOG_FILE, "a", encoding="utf-8", buffering=1)
    sys.stdout = sys.stderr = _log


def resource_path(rel):
    """Path to a bundled resource (works from source and from the exe)."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, rel)


def show_error(message):
    """Pop up an error box (the exe has no console to print to)."""
    try:
        import ctypes
        ctypes.windll.user32.MessageBoxW(0, message, APP_NAME, 0x10)
    except Exception:
        print(message, file=sys.stderr)


def pick_port():
    """Use 5000 if free (so ESP32 gauges can find the app), else any free port."""
    for port in (PREFERRED_PORT, 0):
        s = socket.socket()
        try:
            s.bind(("127.0.0.1", port))
            return s.getsockname()[1]
        except OSError:
            continue
        finally:
            s.close()
    raise RuntimeError("No free network port available.")


def wait_for_server(port, timeout=20):
    end = time.time() + timeout
    while time.time() < end:
        try:
            with socket.create_connection(("127.0.0.1", port), timeout=0.5):
                return True
        except OSError:
            time.sleep(0.2)
    return False


def main():
    try:
        # Importing app.py connects to the database (db.init()).
        from app import app
    except Exception:
        err = traceback.format_exc()
        print(err, file=sys.stderr)
        show_error(
            "The app could not start.\n\n"
            "Most likely it cannot reach the database - check your internet "
            "connection and that .env.local is in the install folder.\n\n"
            f"Details were saved to:\n{LOG_FILE}\n\n{err.strip().splitlines()[-1]}"
        )
        sys.exit(1)

    app.template_folder = resource_path("templates")
    app.static_folder = resource_path("static")

    # Set SMRT_ALLOW_LAN=1 in .env.local to let other devices on the Wi-Fi
    # (e.g. ESP32 tyre gauges) reach this app at http://<this-pc-ip>:5000.
    host = "0.0.0.0" if os.environ.get("SMRT_ALLOW_LAN") == "1" else "127.0.0.1"
    port = pick_port()

    threading.Thread(
        target=lambda: app.run(host=host, port=port, debug=False,
                               use_reloader=False, threaded=True),
        daemon=True,
    ).start()

    if not wait_for_server(port):
        show_error("The app's internal server did not start in time.\n\nSee: " + LOG_FILE)
        sys.exit(1)

    import webview
    webview.settings["ALLOW_DOWNLOADS"] = True      # Excel exports
    webview.create_window(
        APP_NAME, f"http://127.0.0.1:{port}",
        width=1280, height=820, min_size=(420, 600),
    )
    webview.start()


if __name__ == "__main__":
    main()
