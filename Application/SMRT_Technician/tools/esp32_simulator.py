import random
import paho.mqtt.client as mqtt

# ---------- CHANGE THESE ----------
DEVICE_NUMBER = 2                      # 1, 2 or 3  (2 = ESP_002)
TOPIC_PREFIX = "smrt-2d736b85"   # must be the same as MQTT_TOPIC_PREFIX in smrt.properties
# -----------------------------------

BROKER_HOST = "test.mosquitto.org"     # Eclipse's free public broker (no login)
BROKER_PORT = 1883

topic = f"{TOPIC_PREFIX}/ESP_{DEVICE_NUMBER:03d}/measurement"

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2)
client.connect(BROKER_HOST, BROKER_PORT)
client.loop_start()

print(f"Pretending to be Device {DEVICE_NUMBER}. Publishing to {topic}")
while input("Press Enter to send a reading (q + Enter to quit): ").lower() != "q":
    base = random.uniform(1.5, 9.0)
    count = random.randint(4, 6)                 # the gauge may send 4, 5, 6 ... readings
    readings = [round(random.gauss(base, 0.06), 2) for _ in range(count)]
    average = round(sum(readings) / count, 2)    # the LAST value is always the average
    message = ";".join(f"{r:.2f}" for r in readings + [average])
    client.publish(topic, message).wait_for_publish()
    print("sent", message)

client.loop_stop()
client.disconnect()
