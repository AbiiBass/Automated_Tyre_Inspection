/*
  TreadDepth V3.6 - ESP32-S3 (YD-ESP32-S3-N16R8)  |  Device ESP_002

  Components
    - Sharp GP2Y0E02B distance sensor (I2C 0x40)
    - Adafruit #938 OLED 128x64 SSD1306 (I2C 0x3D)
    - Scan button    GPIO4  (to GND, active LOW)
    - Standby button GPIO5  (to GND, active LOW)
    - Blue  LED  GPIO6   (scanning)      via 100 ohm
    - Red   LED  GPIO7   (error)         via 330 ohm
    - Green LED  GPIO15  (power / reset) via 330 ohm
    - I2C: SDA = GPIO8, SCL = GPIO9
    - OLED Rst pin = GPIO10 (older #938 board needs its reset wired)

  Libraries (Library Manager):
    Adafruit SSD1306, Adafruit GFX Library, PubSubClient

  Arduino IDE board settings:
    Board: ESP32S3 Dev Module | PSRAM: OPI PSRAM | Flash Size: 16MB
    USB CDC On Boot: Enabled (so Serial Monitor works over the USB port)
*/

#include <Arduino.h>
#include <Wire.h>
#include <WiFi.h>
#include <PubSubClient.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>

// ======================= CHANGE THESE =======================
const char* WIFI_SSID     = "ABIRAMI_LAPTOP";
const char* WIFI_PASS     = "HolaAmigo";

const int   DEVICE_NUMBER = 2;                       // 1, 2 or 3  (2 = ESP_002)
const char* TOPIC_PREFIX  = "smrt-2d736b85";         // same as MQTT_TOPIC_PREFIX in smrt.properties
const char* BROKER_HOST   = "test.mosquitto.org";    // free public broker (no login)
const uint16_t BROKER_PORT = 1883;

// Depth calculation
// AUTO_BASELINE = true : the closest point in the scan (top of the tread block)
//                        is treated as depth 0, everything farther is groove depth.
// AUTO_BASELINE = false: use the fixed sensor-to-tread-surface distance below.
const bool  AUTO_BASELINE        = true;
const float SURFACE_DISTANCE_CM  = 10.0f;
// ============================================================

// ---------------------- Pins ----------------------
constexpr uint8_t PIN_SDA         = 8;
constexpr uint8_t PIN_SCL         = 9;
constexpr uint8_t PIN_SCAN_BTN    = 4;
constexpr uint8_t PIN_STANDBY_BTN = 5;
constexpr uint8_t PIN_LED_BLUE    = 6;
constexpr uint8_t PIN_LED_RED     = 7;
constexpr uint8_t PIN_LED_GREEN   = 15;
constexpr uint8_t PIN_OLED_RST    = 10;

// ---------------------- I2C devices ----------------------
constexpr uint8_t OLED_ADDR     = 0x3D;   // tried first
constexpr uint8_t OLED_ADDR_ALT = 0x3C;   // fallback
constexpr uint8_t SENSOR_ADDR = 0x40;
constexpr uint8_t REG_DISTANCE = 0x5E;   // Distance[11:4], then 0x5F = Distance[3:0]
constexpr uint8_t REG_SHIFT    = 0x35;   // shift bit (sets max range)

// ---------------------- Scan settings ----------------------
constexpr uint32_t SCAN_DURATION_MS   = 5000;   // scan runs for 5 seconds
constexpr uint32_t SAMPLE_INTERVAL_MS = 30;
constexpr int      MAX_SAMPLES        = 400;
constexpr int      TOP_N              = 5;      // deepest 5 points
constexpr float    SENSOR_MIN_CM      = 4.0f;   // GP2Y0E02B range 4 - 50 cm
constexpr float    SENSOR_MAX_CM      = 50.0f;

// ---------------------- Globals ----------------------
Adafruit_SSD1306 display(128, 64, &Wire, PIN_OLED_RST);
WiFiClient wifiClient;
PubSubClient mqtt(wifiClient);

bool    oledOk      = false;
bool    errorActive = false;
uint8_t sensorShift = 2;
char    topic[64];
String  clientId;
String  statusLine  = "";
float   samples[MAX_SAMPLES];

// ---------------------- Debounced button ----------------------
struct Button {
  uint8_t  pin;
  bool     lastReading;
  bool     stableState;
  uint32_t lastChange;
  explicit Button(uint8_t p) : pin(p), lastReading(HIGH), stableState(HIGH), lastChange(0) {}
  bool pressed() {                       // true once per press (falling edge)
    bool r = digitalRead(pin);
    uint32_t now = millis();
    if (r != lastReading) { lastReading = r; lastChange = now; }
    if ((now - lastChange) > 30 && r != stableState) {
      stableState = r;
      if (stableState == LOW) return true;
    }
    return false;
  }
};
Button scanBtn(PIN_SCAN_BTN);
Button standbyBtn(PIN_STANDBY_BTN);

// ======================= LED / error helpers =======================
void setError(const char* why) {
  errorActive = true;
  digitalWrite(PIN_LED_RED, HIGH);
  Serial.printf("[ERROR] %s\n", why);
}

void clearError() {
  errorActive = false;
  digitalWrite(PIN_LED_RED, LOW);
}

// ======================= OLED helpers =======================
void oledCentered(const char* txt, int y, uint8_t size) {
  int16_t x1, y1; uint16_t w, h;
  display.setTextSize(size);
  display.getTextBounds(txt, 0, y, &x1, &y1, &w, &h);
  display.setCursor((128 - (int)w) / 2, y);
  display.print(txt);
}

void showPowerOn() {
  if (!oledOk) return;
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  oledCentered("POWER ON", 14, 2);
  oledCentered(statusLine.c_str(), 46, 1);
  display.display();
}

void showScanning(float secLeft, int count) {
  if (!oledOk) return;
  char buf[24];
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  oledCentered("Scanning", 6, 2);
  snprintf(buf, sizeof(buf), "Time left: %.1fs", secLeft);
  oledCentered(buf, 36, 1);
  snprintf(buf, sizeof(buf), "Readings: %d", count);
  oledCentered(buf, 50, 1);
  display.display();
}

void showCompleted(const float top[], float avg, const char* mqttStatus) {
  if (!oledOk) return;
  char buf[32];
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  oledCentered("Completed", 0, 2);
  snprintf(buf, sizeof(buf), "Avg %.2f mm", avg);
  oledCentered(buf, 20, 2);
  snprintf(buf, sizeof(buf), "%.1f %.1f %.1f %.1f %.1f", top[0], top[1], top[2], top[3], top[4]);
  oledCentered(buf, 42, 1);
  oledCentered(mqttStatus, 54, 1);
  display.display();
}

void showError(const char* line1, const char* line2) {
  if (!oledOk) return;
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  oledCentered("ERROR", 6, 2);
  oledCentered(line1, 34, 1);
  oledCentered(line2, 46, 1);
  display.display();
}

// ======================= Sensor =======================
// returns 0 = ok, 1 = out of range, -1 = I2C failure
int readDistanceCm(float &cm) {
  Wire.beginTransmission(SENSOR_ADDR);
  Wire.write(REG_DISTANCE);
  if (Wire.endTransmission() != 0) return -1;
  if (Wire.requestFrom((int)SENSOR_ADDR, 2) != 2) return -1;
  uint8_t hi = Wire.read();
  uint8_t lo = Wire.read();
  int raw = ((int)hi << 4) | (lo & 0x0F);
  cm = raw / 16.0f / (float)(1 << sensorShift);
  return (cm >= SENSOR_MIN_CM && cm <= SENSOR_MAX_CM) ? 0 : 1;
}

bool i2cPresent(uint8_t addr) {
  Wire.beginTransmission(addr);
  return Wire.endTransmission() == 0;
}

// ======================= Network =======================
bool connectWiFi(uint32_t timeoutMs) {
  if (WiFi.status() == WL_CONNECTED) return true;
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  uint32_t start = millis();
  while (WiFi.status() != WL_CONNECTED && (millis() - start) < timeoutMs) delay(250);
  return WiFi.status() == WL_CONNECTED;
}

bool connectMQTT() {
  if (mqtt.connected()) return true;
  for (int i = 0; i < 3 && !mqtt.connected(); i++) {
    if (mqtt.connect(clientId.c_str())) break;
    delay(500);
  }
  return mqtt.connected();
}

bool ensureNetwork() {
  if (!connectWiFi(10000)) return false;
  return connectMQTT();
}

bool publishResult(const float top[], float avg) {
  if (!ensureNetwork()) return false;
  char msg[64];
  // 5 deepest values + average, "x.xx;x.xx;x.xx;x.xx;x.xx;avg" (same format as the Python test)
  snprintf(msg, sizeof(msg), "%.2f;%.2f;%.2f;%.2f;%.2f;%.2f",
           top[0], top[1], top[2], top[3], top[4], avg);
  bool ok = mqtt.publish(topic, msg);
  mqtt.loop();
  delay(50);
  Serial.printf("[MQTT] %s -> %s : %s\n", topic, msg, ok ? "sent" : "FAILED");
  return ok;
}

// ======================= Standby / reset =======================
void doReset() {
  digitalWrite(PIN_LED_BLUE, LOW);
  digitalWrite(PIN_LED_RED, LOW);
  if (oledOk) {
    display.clearDisplay();
    display.setTextColor(SSD1306_WHITE);
    oledCentered("RESET", 20, 3);
    display.display();
  }
  for (int i = 0; i < 3; i++) {            // green blinks 3 times
    digitalWrite(PIN_LED_GREEN, LOW);  delay(180);
    digitalWrite(PIN_LED_GREEN, HIGH); delay(180);
  }
  digitalWrite(PIN_LED_GREEN, HIGH);       // back on, then restart the board
  ESP.restart();
}

// ======================= Scan =======================
enum ScanResult { SCAN_OK, SCAN_SENSOR_FAIL, SCAN_NOT_ENOUGH };

ScanResult runScan(float top[TOP_N], float &avg) {
  int n = 0, i2cFail = 0;
  uint32_t start = millis(), lastSample = 0, lastDraw = 0;

  digitalWrite(PIN_LED_BLUE, HIGH);        // blue ON while scanning
  while ((millis() - start) < SCAN_DURATION_MS) {
    if (standbyBtn.pressed()) doReset();   // standby works during a scan too
    uint32_t now = millis();

    if (now - lastSample >= SAMPLE_INTERVAL_MS) {
      lastSample = now;
      float cm;
      int rc = readDistanceCm(cm);
      if (rc == 0 && n < MAX_SAMPLES) samples[n++] = cm;
      else if (rc < 0) i2cFail++;
    }
    if (now - lastDraw >= 250) {
      lastDraw = now;
      showScanning((SCAN_DURATION_MS - (now - start)) / 1000.0f, n);
    }
    mqtt.loop();
    delay(1);
  }
  digitalWrite(PIN_LED_BLUE, LOW);         // blue OFF when done

  if (n < TOP_N) return (i2cFail > n) ? SCAN_SENSOR_FAIL : SCAN_NOT_ENOUGH;

  // distance (cm) -> groove depth (mm)
  float baseline = SURFACE_DISTANCE_CM;
  if (AUTO_BASELINE) {
    baseline = samples[0];
    for (int i = 1; i < n; i++) if (samples[i] < baseline) baseline = samples[i];
  }
  for (int i = 0; i < n; i++) {
    float d = (samples[i] - baseline) * 10.0f;
    samples[i] = d < 0 ? 0 : d;
  }

  // pick the deepest 5 points (largest depth first)
  for (int k = 0; k < TOP_N; k++) {
    int best = k;
    for (int i = k + 1; i < n; i++) if (samples[i] > samples[best]) best = i;
    float t = samples[k]; samples[k] = samples[best]; samples[best] = t;
    top[k] = roundf(samples[k] * 100.0f) / 100.0f;
  }
  float sum = 0;
  for (int k = 0; k < TOP_N; k++) sum += top[k];
  avg = roundf((sum / TOP_N) * 100.0f) / 100.0f;
  return SCAN_OK;
}

void handleScan() {
  clearError();
  float top[TOP_N], avg = 0;
  ScanResult r = runScan(top, avg);

  if (r == SCAN_SENSOR_FAIL) {
    setError("Sensor read failed");
    showError("Sensor read failed", "Check wiring");
    return;
  }
  if (r == SCAN_NOT_ENOUGH) {
    setError("Not enough valid readings");
    showError("Too few valid points", "Check distance 4-50cm");
    return;
  }

  Serial.printf("[SCAN] top5: %.2f %.2f %.2f %.2f %.2f  avg: %.2f mm\n",
                top[0], top[1], top[2], top[3], top[4], avg);
  showCompleted(top, avg, "MQTT: sending...");
  bool ok = publishResult(top, avg);
  if (!ok) setError("MQTT send failed");
  showCompleted(top, avg, ok ? "MQTT: sent" : "MQTT: FAILED");
}

// ======================= Setup / loop =======================
void setup() {
  pinMode(PIN_LED_GREEN, OUTPUT);
  pinMode(PIN_LED_BLUE,  OUTPUT);
  pinMode(PIN_LED_RED,   OUTPUT);
  digitalWrite(PIN_LED_GREEN, HIGH);       // green ON as soon as power is on
  digitalWrite(PIN_LED_BLUE,  LOW);
  digitalWrite(PIN_LED_RED,   LOW);
  pinMode(PIN_SCAN_BTN,    INPUT_PULLUP);
  pinMode(PIN_STANDBY_BTN, INPUT_PULLUP);

  Serial.begin(115200);
  delay(200);

  Wire.begin(PIN_SDA, PIN_SCL);
  Wire.setClock(400000);

  // pulse the OLED reset pin, then find the display at 0x3D (or 0x3C)
  pinMode(PIN_OLED_RST, OUTPUT);
  digitalWrite(PIN_OLED_RST, HIGH); delay(10);
  digitalWrite(PIN_OLED_RST, LOW);  delay(10);
  digitalWrite(PIN_OLED_RST, HIGH); delay(10);
  uint8_t oledAddr = i2cPresent(OLED_ADDR) ? OLED_ADDR : OLED_ADDR_ALT;
  oledOk = display.begin(SSD1306_SWITCHCAPVCC, oledAddr);
  if (!oledOk) setError("OLED not found");
  statusLine = "Starting...";
  showPowerOn();                           // OLED: POWER ON

  // sensor check
  if (i2cPresent(SENSOR_ADDR)) {
    Wire.beginTransmission(SENSOR_ADDR);
    Wire.write(REG_SHIFT);
    if (Wire.endTransmission() == 0 && Wire.requestFrom((int)SENSOR_ADDR, 1) == 1) {
      sensorShift = Wire.read() & 0x07;
    }
  } else {
    setError("Distance sensor not found");
  }

  // network
  char idbuf[40];
  snprintf(topic, sizeof(topic), "%s/ESP_%03d/measurement", TOPIC_PREFIX, DEVICE_NUMBER);
  snprintf(idbuf, sizeof(idbuf), "ESP_%03d-%08X", DEVICE_NUMBER, (uint32_t)ESP.getEfuseMac());
  clientId = idbuf;
  mqtt.setServer(BROKER_HOST, BROKER_PORT);
  mqtt.setKeepAlive(30);

  statusLine = "WiFi connecting...";
  showPowerOn();
  if (connectWiFi(15000)) {
    statusLine = "WiFi OK, MQTT...";
    showPowerOn();
    statusLine = connectMQTT() ? "WiFi OK | MQTT OK" : "WiFi OK | MQTT FAIL";
    if (!mqtt.connected()) setError("MQTT connect failed");
  } else {
    statusLine = "WiFi FAILED";
    setError("WiFi connect failed");
  }
  showPowerOn();
  Serial.printf("[BOOT] Device ESP_%03d, topic: %s\n", DEVICE_NUMBER, topic);
}

void loop() {
  mqtt.loop();
  if (standbyBtn.pressed()) doReset();
  if (scanBtn.pressed())    handleScan();
}
