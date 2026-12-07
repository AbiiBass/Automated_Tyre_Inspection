# Mosquitto broker setup (Ubuntu / Debian server)

The ESP32 gauges publish their readings to an MQTT broker. The **Flask web app** (this project) and the
**SMRT Technician Android app** both subscribe to it, so a gauge works with either. You can start with the
free public test broker (nothing to install, see the README); for real use run your own broker as below.

You need a small cloud server with a public IP and a DNS name (e.g. mqtt.yourcompany.com).
Open **TCP 8883** in the server's firewall / security group.

```bash
# 1. Install
sudo apt update && sudo apt install -y mosquitto mosquitto-clients certbot

# 2. TLS certificate (Let's Encrypt) - stop anything on port 80 first
sudo certbot certonly --standalone -d mqtt.yourcompany.com
sudo mkdir -p /etc/mosquitto/certs
sudo cp /etc/letsencrypt/live/mqtt.yourcompany.com/fullchain.pem /etc/mosquitto/certs/
sudo cp /etc/letsencrypt/live/mqtt.yourcompany.com/privkey.pem   /etc/mosquitto/certs/
sudo chown mosquitto: /etc/mosquitto/certs/*.pem && sudo chmod 640 /etc/mosquitto/certs/privkey.pem
#    (certificates renew every ~60 days: re-copy them and restart, e.g. from a certbot deploy hook)

# 3. Config + access rules (files are in this folder)
sudo cp mosquitto.conf /etc/mosquitto/conf.d/smrt.conf
sudo cp acl.conf       /etc/mosquitto/acl.conf

# 4. Two logins: one for the gauges, one for the apps (you will be asked for each password)
sudo mosquitto_passwd -c /etc/mosquitto/passwd esp_publisher
sudo mosquitto_passwd    /etc/mosquitto/passwd smrt_app
sudo chown mosquitto: /etc/mosquitto/passwd /etc/mosquitto/acl.conf

# 5. Start
sudo systemctl enable --now mosquitto
sudo systemctl restart mosquitto
sudo journalctl -u mosquitto -n 30        # look for "Opening ipv4 listen socket on port 8883"
```

## Quick test from any computer (replace host + password)
```bash
# terminal 1 - pretend to be the app / server
mosquitto_sub -h mqtt.yourcompany.com -p 8883 --capath /etc/ssl/certs -u smrt_app -P '<app password>' -t 'smrt/+/measurement' -v
# terminal 2 - pretend to be the gauge
mosquitto_pub -h mqtt.yourcompany.com -p 8883 --capath /etc/ssl/certs -u esp_publisher -P '<gauge password>' -t 'smrt/ESP_002/measurement' -m '1.1;1.2;1.3;1.2;1.1;1.18'
```

## Where the values go
| Place | Setting |
|---|---|
| **Flask web app** (`.env.local`, or the environment variables on Render) | `MQTT_URI=ssl://mqtt.yourcompany.com:8883`, `MQTT_USER=smrt_app`, `MQTT_PASSWORD=...`, `MQTT_TOPIC_PREFIX=smrt` |
| Android app | `smrt.properties`: the same four `MQTT_...` lines |
| Python simulator | `tools/esp32_simulator.py` reads the same `MQTT_...` values from `.env.local` / the environment |
| Real ESP32 firmware | publish to `smrt/ESP_00N/measurement` with the `esp_publisher` login |

The acl.conf in this folder uses the topic prefix **`smrt`**, so set `MQTT_TOPIC_PREFIX=smrt` everywhere
(or edit the topic lines in acl.conf if you prefer another prefix).

## Notes for the web app
* The Flask server is the MQTT client (a browser cannot talk to a TCP broker). It connects from wherever
  it runs (your laptop behind ngrok, or Render) - it only needs **outbound** access to port 8883.
* Run **one** server process (one gunicorn worker): two processes would both receive every reading and
  the "who is listening" state lives in memory. See the README.
* The server reconnects by itself every 4 seconds if the broker goes away; the light on the technician home
  page shows green "Server is running", gold "Connecting...", or red "Server error" (tap it to retry).

## Plain (no TLS) broker for a quick local test only
Add to the config instead of the TLS listener, and use `MQTT_URI=tcp://<server-ip>:1883`:
```
listener 1883
allow_anonymous false
password_file /etc/mosquitto/passwd
acl_file /etc/mosquitto/acl.conf
```
Never use plain port 1883 over the internet: the passwords and readings would travel unencrypted.
