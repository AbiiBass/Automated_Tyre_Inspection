"""Print every gauge reading that reaches the broker (run it in a second window to troubleshoot).

Uses the same MQTT_* settings as the web app (.env.local / environment); with nothing set it
listens on the free public test broker with the built-in topic prefix.
On a private broker use the app login (smrt_app): the gauge login is not allowed to read readings.

    python3 tools/listen_test.py
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

try:
    from dotenv import load_dotenv
    load_dotenv(os.path.join(os.path.dirname(HERE), ".env.local"))
except ImportError:
    pass

import paho.mqtt.client as mqtt                 # noqa: E402
import esp_mqtt                                 # noqa: E402

cfg = esp_mqtt.load_config()
client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, protocol=mqtt.MQTTv311)
if cfg["user"]:
    client.username_pw_set(cfg["user"], cfg["password"])
if cfg["tls"]:
    client.tls_set()


def on_connect(c, u, f, rc, p=None):
    print(f"Connected to {cfg['host']}:{cfg['port']}, waiting for readings on {cfg['prefix']}/+/measurement ...")
    c.subscribe(f"{cfg['prefix']}/+/measurement")


client.on_connect = on_connect
client.on_message = lambda c, u, m: print("received:", m.topic, m.payload.decode("utf-8", "replace"))
client.connect(cfg["host"], cfg["port"])
client.loop_forever()
