"""
MQTT link to the ESP32 tyre gauges.

This replaces the old "ESP32 POSTs to /api/esp/measurement over HTTPS" design
and is the same protocol the SMRT Technician Android app uses
(see EspReceiver.kt there), so a gauge works with BOTH the phone app and the
web app without any change:

    ESP32  --publish-->  <prefix>/<DEVICE_ID>/measurement   "r1;r2;...;rN;avg"
                         (any number of readings; the LAST value is the average)
    server --publish-->  <prefix>/<DEVICE_ID>/ack           small JSON reply

    e.g.  smrt-2d736b85/ESP_002/measurement   1.10;1.15;1.12;1.08;1.11;1.11

A browser cannot speak MQTT over a plain TCP broker, so the Flask server is
the MQTT client: it stays subscribed to  <prefix>/+/measurement  and hands each
reading to the technician whose tyre box is waiting for that device (the
browser still polls /technician/esp/poll, exactly as before). This module owns
only the connection (connect, subscribe, retry, publish the ack, report the
link state); what a message MEANS is decided by the callback app.py supplies.

Settings (environment variables / .env.local, same names as the Android app's
smrt.properties):

    MQTT_URI           tcp://host:1883  or  ssl://host:8883
                       blank (or containing "your-broker") = Eclipse's free
                       public test broker, built in, no login
    MQTT_USER / MQTT_PASSWORD     only for a private broker
    MQTT_TOPIC_PREFIX  topic prefix (default smrt-2d736b85 on the public broker;
                       use "smrt" with the broker/acl.conf in this project)
    MQTT_ENABLED       set to 0 to switch the link off (tests, offline work)

Only one process may run the link: the arming state lives in memory (see
app.py), so run a single server process / gunicorn worker.
"""
import json
import os
import threading
import uuid
from datetime import datetime
from urllib.parse import urlparse

import paho.mqtt.client as mqtt

# Eclipse's free public broker. Same built-in default as the Android app, so
# both work out of the box with nothing configured. Anyone can read/publish on
# a public broker: the private topic prefix is the only privacy.
PUBLIC_URI = "tcp://test.mosquitto.org:1883"
PUBLIC_PREFIX = "smrt-2d736b85"

RETRY_SECONDS = 4          # same retry pause as the Android app
KEEPALIVE_SECONDS = 30     # same keep-alive as the Android app

CONNECTING = "connecting"
CONNECTED = "connected"
OFFLINE = "offline"
DISABLED = "disabled"


def load_config(env=None):
    """Broker settings from the environment, with the same rules the Android
    app's build.gradle applies (blank address -> public broker + its prefix)."""
    env = os.environ if env is None else env
    uri_raw = (env.get("MQTT_URI") or "").strip()
    use_public = (not uri_raw) or ("your-broker" in uri_raw)

    if use_public:
        uri, user, password, prefix = PUBLIC_URI, "", "", PUBLIC_PREFIX
    else:
        uri = uri_raw
        user = (env.get("MQTT_USER") or "").strip()
        password = env.get("MQTT_PASSWORD") or ""
        prefix = (env.get("MQTT_TOPIC_PREFIX") or PUBLIC_PREFIX).strip().strip("/") or PUBLIC_PREFIX

    parsed = urlparse(uri if "://" in uri else "tcp://" + uri)
    tls = (parsed.scheme or "tcp").lower() in ("ssl", "mqtts", "tls")
    host = parsed.hostname or uri
    port = parsed.port or (8883 if tls else 1883)

    enabled = (env.get("MQTT_ENABLED", "1") or "1").strip().lower() not in ("0", "false", "no", "off")
    return {
        "uri": uri, "host": host, "port": port, "tls": tls,
        "user": user, "password": password, "prefix": prefix,
        "public": use_public, "enabled": enabled,
    }


def _stamp():
    return datetime.now().strftime("%H:%M:%S")


class EspLink:
    """One MQTT connection, shared by the whole server.

    on_measurement(device_id, payload_text) -> (note, ack_dict_or_None)
        Called for every reading on <prefix>/<device>/measurement.
        `note` is a short human-readable outcome (kept for troubleshooting);
        `ack_dict` is published to <prefix>/<device>/ack when not None.
    """

    def __init__(self, config, on_measurement):
        self.cfg = config
        self._on_measurement = on_measurement
        self._lock = threading.RLock()
        self._client = None
        self._running = False
        self._state = DISABLED if not config["enabled"] else OFFLINE
        self._detail = ""
        self._last_message = ""

    # ------------------------------------------------------------ properties
    @property
    def prefix(self):
        return self.cfg["prefix"]

    def _set(self, state, detail=""):
        with self._lock:
            self._state = state
            self._detail = detail

    def status(self):
        """Safe to send to the browser (no credentials)."""
        with self._lock:
            return {
                "link": self._state,
                "detail": self._detail,
                "last_message": self._last_message,
                "public_broker": bool(self.cfg["public"]),
            }

    # ------------------------------------------------------------ lifecycle
    def ensure_started(self):
        """Start on first use. Called from the technician routes, so the link
        is only ever opened in the process that actually serves requests
        (never in a debug-reloader parent, never at import time)."""
        if not self.cfg["enabled"]:
            return self
        with self._lock:
            if not self._running:
                self._start_locked()
        return self

    def _start_locked(self):
        self._running = True
        self._set(CONNECTING)
        cfg = self.cfg
        client = mqtt.Client(
            mqtt.CallbackAPIVersion.VERSION2,
            client_id="smrt-web-" + uuid.uuid4().hex[:8],
            protocol=mqtt.MQTTv311,
            clean_session=True,
        )
        if cfg["user"]:                      # public test brokers need no login
            client.username_pw_set(cfg["user"], cfg["password"])
        if cfg["tls"]:
            client.tls_set()                 # verify against the system CA bundle
        # Our own fixed retry pause, like the Android app (also covers the first connect).
        client.reconnect_delay_set(min_delay=RETRY_SECONDS, max_delay=RETRY_SECONDS)
        client.on_connect = self._on_connect
        client.on_disconnect = self._on_disconnect
        client.on_connect_fail = self._on_connect_fail
        client.on_message = self._on_message
        self._client = client
        try:
            client.connect_async(cfg["host"], cfg["port"], keepalive=KEEPALIVE_SECONDS)
            client.loop_start()              # network thread; retries until it connects
        except Exception as exc:             # bad host name, TLS setup problem...
            self._set(OFFLINE, str(exc)[:80])

    def stop(self):
        with self._lock:
            self._running = False
            client, self._client = self._client, None
            if self.cfg["enabled"]:
                self._set(OFFLINE)
        if client is not None:
            try:
                client.disconnect()
            except Exception:
                pass
            try:
                client.loop_stop()
            except Exception:
                pass

    def reconnect(self):
        """The red light was tapped: try again right away (like the app's
        ensureConnected). Does nothing while already connected."""
        if not self.cfg["enabled"]:
            return self
        with self._lock:
            if self._running and self._state == CONNECTED:
                return self
        self.stop()
        with self._lock:
            self._start_locked()
        return self

    # ------------------------------------------------------------ callbacks
    # (run on paho's network thread; ignore anything from a replaced client)
    def _current(self, client):
        return client is self._client

    def _on_connect(self, client, userdata, flags, reason_code, properties=None):
        if not self._current(client):
            return
        failed = getattr(reason_code, "is_failure", reason_code != 0)
        if failed:
            self._set(OFFLINE, f"broker refused the connection: {reason_code}")
            return
        self._set(CONNECTED)
        # Clean session: the subscription must be renewed on every (re)connect.
        client.subscribe(f"{self.prefix}/+/measurement", qos=0)

    def _on_disconnect(self, client, userdata, disconnect_flags, reason_code=None, properties=None):
        if not self._current(client) or not self._running:
            return
        with self._lock:
            if self._state == OFFLINE and self._detail:
                return          # keep the more useful reason already recorded (e.g. wrong password)
        self._set(OFFLINE, "connection lost" if reason_code is None else f"connection lost ({reason_code})")

    def _on_connect_fail(self, client, userdata):
        if not self._current(client):
            return
        self._set(OFFLINE, f"cannot reach {self.cfg['host']}:{self.cfg['port']}")

    def _on_message(self, client, userdata, msg):
        # topic = <prefix>/<DEVICE_ID>/measurement
        parts = msg.topic.split("/")
        if len(parts) < 3:
            return
        device = parts[-2].strip().upper()
        payload = msg.payload.decode("utf-8", errors="replace")
        try:
            note, ack = self._on_measurement(device, payload)
        except Exception as exc:             # never let a bad message kill the network thread
            note, ack = f"error: {exc}", None
        with self._lock:
            self._last_message = f"{device} at {_stamp()} - {note}"
        if ack is not None:
            self.publish_ack(device, ack)

    # ------------------------------------------------------------ publishing
    def publish_ack(self, device, body):
        """Reply on <prefix>/<DEVICE_ID>/ack (best effort, QoS 0, not retained)."""
        client = self._client
        try:
            if client is not None and client.is_connected():
                client.publish(
                    f"{self.prefix}/{device}/ack",
                    json.dumps(body, separators=(",", ":")).encode("utf-8"),
                    qos=0, retain=False,
                )
        except Exception:
            pass
