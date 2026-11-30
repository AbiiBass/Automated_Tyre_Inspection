# Mosquitto broker setup (Ubuntu / Debian server)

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

# 4. Two logins: one for the gauges, one for the app (you will be asked for each password)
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
# terminal 1 - pretend to be the app
mosquitto_sub -h mqtt.yourcompany.com -p 8883 --capath /etc/ssl/certs -u smrt_app -P '<app password>' -t 'smrt/+/measurement' -v
# terminal 2 - pretend to be the gauge
mosquitto_pub -h mqtt.yourcompany.com -p 8883 --capath /etc/ssl/certs -u esp_publisher -P '<gauge password>' -t 'smrt/ESP_002/measurement' -m '1.1;1.2;1.3;1.2;1.1;1.18'
```

## Where the values go
| Place | Setting |
|---|---|
| Android app | `smrt.properties`: `MQTT_URI=ssl://mqtt.yourcompany.com:8883`, `MQTT_USER=smrt_app`, `MQTT_PASSWORD=...` |
| Python simulator | top of `tools/esp32_simulator.py`: `BROKER_HOST`, `MQTT_PASSWORD`, and `DEVICE_NUMBER` |
| Real ESP32 firmware | publish to `smrt/ESP_00N/measurement` with the `esp_publisher` login |

## Plain (no TLS) broker for a quick local test only
Add to the config instead of the TLS listener, and use `MQTT_URI=tcp://<server-ip>:1883` and `USE_TLS = False`:
```
listener 1883
allow_anonymous false
password_file /etc/mosquitto/passwd
acl_file /etc/mosquitto/acl.conf
```
Never use plain port 1883 over the internet: the passwords and readings would travel unencrypted.
