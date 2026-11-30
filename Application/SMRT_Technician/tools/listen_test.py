import paho.mqtt.client as mqtt

TOPIC_PREFIX = "smrt-2d736b85"        # same as in esp32_simulator.py and the app

client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2)
client.on_connect = lambda c, u, f, rc, p=None: (print("Connected to broker, waiting for readings..."), c.subscribe(f"{TOPIC_PREFIX}/+/measurement"))
client.on_message = lambda c, u, m: print("received:", m.topic, m.payload.decode())
client.connect("test.mosquitto.org", 1883)
client.loop_forever()
