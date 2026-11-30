"""Pretend to be an ESP32 gauge: publishes readings to the MQTT broker.

Uses the SAME broker settings as the web app (MQTT_URI / MQTT_USER / MQTT_PASSWORD /
MQTT_TOPIC_PREFIX from .env.local or the environment). With nothing set it uses Eclipse's
free public test broker and the built-in topic prefix, exactly like the web app and the
Android app, so it just works.

    python3 tools/esp32_simulator.py                 # Device 2, press Enter to send a random reading
    python3 tools/esp32_simulator.py 3               # Device 3 (a lone 1, 2 or 3)
    python3 tools/esp32_simulator.py ESP_001 1.1 1.2 1.3 1.2 1.1         # send once: 5 readings (average added)
    python3 tools/esp32_simulator.py ESP_001 1.1 1.2 1.3 1.2 1.1 1.18    # send once: 6 values exactly as given

Then, in the app: choose the same device on the home page, open Add Vehicle and tap a tyre box
("Listening..."), and run this. The reply the app publishes (success / error) is printed.

Needs:  pip install paho-mqtt     (python-dotenv is optional: reads .env.local if installed)
"""
import json
import os
import random
import sys
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

try:                                            # pick up .env.local like the web app does
    from dotenv import load_dotenv
    load_dotenv(os.path.join(os.path.dirname(HERE), ".env.local"))
except ImportError:
    pass

import paho.mqtt.client as mqtt                 # noqa: E402
import esp_mqtt                                 # noqa: E402  (same settings rules as the web app)

DEVICE_NUMBER = 2                               # used when no device is given on the command line (1, 2 or 3)

args = sys.argv[1:]
device = f"ESP_{DEVICE_NUMBER:03d}"
if len(args) == 1 and args[0] in ("1", "2", "3"):           # "3" alone -> Device 3 (interactive)
    device = f"ESP_{int(args.pop(0)):03d}"
elif args and args[0].upper().startswith("ESP_"):          # "ESP_001 1.1 1.2 ..." -> that device
    device = args.pop(0).upper()

values = [float(v) for v in args]
if values and len(values) == 5:
    values.append(round(sum(values) / 5, 2))
if values and len(values) != 6:
    sys.exit("Give 5 readings (the average is added) or all 6 values, optionally after a device.")

cfg = esp_mqtt.load_config()
topic = f"{cfg['prefix']}/{device}/measurement"
ack_topic = f"{cfg['prefix']}/{device}/ack"

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv311)
if cfg["user"]:
    client.username_pw_set(cfg["user"], cfg["password"])
if cfg["tls"]:
    client.tls_set()
connected = threading.Event()


def on_connect(c, u, f, rc, p=None):
    c.subscribe(ack_topic)                      # the app's reply (may be refused by a private broker's rules: harmless)
    connected.set()


client.on_connect = on_connect
client.on_message = lambda c, u, m: print("  app replied:", m.payload.decode("utf-8", "replace"))
client.connect(cfg["host"], cfg["port"])
client.loop_start()
if not connected.wait(15):
    sys.exit(f"Could not reach the broker at {cfg['host']}:{cfg['port']}")


def reading():
    base = random.uniform(1.5, 9.0)
    r = [round(random.gauss(base, 0.06), 2) for _ in range(5)]
    return r + [round(sum(r) / 5, 2)]


def send(vals):
    message = ";".join(f"{v:.2f}" for v in vals)
    client.publish(topic, message).wait_for_publish()
    print("sent", message)


print(f"Pretending to be {device}. Publishing to {topic}  (broker {cfg['host']}:{cfg['port']})")
if values:
    send(values)
    threading.Event().wait(1.5)                 # give the app a moment to reply
else:
    while input("Press Enter to send a reading (q + Enter to quit): ").lower() != "q":
        send(reading())
        threading.Event().wait(0.8)

client.loop_stop()
client.disconnect()
