import time
import paho.mqtt.client as mqtt

BROKER_HOST = "test.mosquitto.org"
BROKER_PORT = 1883
TOPIC_PREFIX = "smrt-2d736b85"            # same prefix as the ESP32 and your sender script
TOPIC = f"{TOPIC_PREFIX}/#"               # "#" = every device and every sub-topic

def now():
    return time.strftime("%H:%M:%S")

def on_connect(client, userdata, flags, reason_code, properties):
    print(now(), "connected to broker, code:", reason_code)
    client.subscribe(TOPIC, qos=1)        # (re)subscribe on every connect
    print(now(), "listening on", TOPIC)

def on_disconnect(client, userdata, disconnect_flags, reason_code, properties):
    print(now(), "DISCONNECTED, code:", reason_code, "(will try to reconnect)")

def on_message(client, userdata, msg):
    payload = msg.payload.decode(errors="replace")
    print(f"{now()}  {msg.topic}  ->  {payload}")
    values = payload.split(";")
    if len(values) == 6:                  # 5 readings + average
        print("          readings:", ", ".join(values[:5]), "| average:", values[5])

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2)
client.on_connect = on_connect
client.on_disconnect = on_disconnect
client.on_message = on_message

client.connect(BROKER_HOST, BROKER_PORT, keepalive=30)
try:
    client.loop_forever()                 # runs until you press Ctrl+C
except KeyboardInterrupt:
    print("\nstopped")
    client.disconnect()