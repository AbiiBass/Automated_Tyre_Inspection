"""Pretend to be an ESP32 gauge. Usage:

    python3 esp_test_sender.py ESP_002 1.1 1.2 1.3 1.2 1.1 1.18       # values sent exactly as given
    python3 esp_test_sender.py ESP_002 1.1 1.2 1.3 1.18               # ANY number of readings works...
    python3 esp_test_sender.py ESP_002 1.0 1.1 1.2 1.3 1.2 1.1 1.0 1.15   # ...8 readings + the average
    python3 esp_test_sender.py ESP_002 -a 1.1 1.2 1.3 1.2 1.1         # -a: every number is a reading, the average is computed and added
    python3 esp_test_sender.py 1.1 1.2 1.3 1.2 1.1 1.18               # no device given -> uses DEFAULT_DEVICE

The message is  r1;r2;...;rN;avg : any number of readings, and the LAST value is always the
average (so at least 2 numbers: one reading + the average).

Devices: ESP_001 (Device 1), ESP_002 (Device 2), ESP_003 (Device 3).
Select the same device on the technician home page, then tap a tyre box, then run this.
Set SERVER_URL to your ngrok address, or use http://127.0.0.1:5000/... locally
(the desktop app listens on port 5000).
"""
import json
import sys
from urllib.error import HTTPError, URLError
from urllib.request import Request, urlopen

import os

# The desktop app listens on this PC at port 5000. To test through ngrok instead, run
#   set SMRT_SERVER_URL=https://<your-name>.ngrok-free.dev/api/esp/measurement      (Windows cmd)
SERVER_URL = os.environ.get("SMRT_SERVER_URL", "http://127.0.0.1:5000/api/esp/measurement")
API_KEY = "local-test-key"
DEFAULT_DEVICE = "ESP_001"

args = sys.argv[1:]
auto_avg = False
for flag in ("-a", "--auto-avg"):
    if flag in args:
        auto_avg = True
        args.remove(flag)

device = DEFAULT_DEVICE
if args and args[0].upper().startswith("ESP_"):
    device = args.pop(0).upper()

vals = [float(v) for v in args]
if auto_avg:
    if not vals:
        sys.exit("Give at least one reading after -a.")
    vals.append(sum(vals) / len(vals))
if len(vals) < 2:
    sys.exit("Give at least 2 numbers (the readings, then the average as the LAST value), "
             "or use -a to have the average computed from your readings.")

message = ";".join(f"{v:.3f}" for v in vals)
print(f"Device: {device}\nSending: {message}")
req = Request(
    SERVER_URL,
    data=json.dumps({"device_id": device, "value": message}).encode("utf-8"),
    headers={
        "Content-Type": "application/json",
        "X-API-Key": API_KEY,
        "ngrok-skip-browser-warning": "true",
    },
    method="POST",
)
try:
    with urlopen(req, timeout=15) as r:
        print(r.status, r.read().decode("utf-8"))
except HTTPError as exc:
    print("HTTP Error:", exc.code, exc.read().decode("utf-8", errors="replace"))
except URLError as exc:
    print("Send failed:", exc)
