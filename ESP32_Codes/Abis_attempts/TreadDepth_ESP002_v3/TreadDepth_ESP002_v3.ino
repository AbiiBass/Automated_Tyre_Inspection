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

  How a scan works
    Sweep the sensor across the tyre while the scan runs (5 s). The distance trace is a wave:
    flat on the tread blocks, a peak in every groove. The sketch finds the peaks, measures each
    peak against the local tread surface, always picks the best 5 peaks (even if the tyre has
    fewer than 5 grooves) and sends:  d1;d2;d3;d4;d5;average

  Libraries (Library Manager): Adafruit SSD1306, Adafruit GFX Library  (no MQTT library needed)

  Arduino IDE board settings:
    Board: ESP32S3 Dev Module | PSRAM: OPI PSRAM | Flash Size: 16MB
    Upload port: use the COM / UART USB-C port. USB CDC On Boot: Disabled.
    Serial Monitor / Plotter speed: 115200
*/

#include <Arduino.h>
#include <Wire.h>
#include <WiFi.h>
#include <Adafruit_GFX.h>
#include <Adafruit_SSD1306.h>

// ======================= CHANGE THESE =======================
const char* WIFI_SSID     = "ABIRAMI_LAPTOP";
const char* WIFI_PASS     = "HolaAmigo";

const int   DEVICE_NUMBER = 2;                       // 1, 2 or 3  (2 = ESP_002)
const char* TOPIC_PREFIX  = "smrt-2d736b85";         // same as MQTT_TOPIC_PREFIX in smrt.properties
const char* BROKER_HOST   = "test.mosquitto.org";    // free public broker (no login)
const uint16_t BROKER_PORT = 1883;

// ---- Geometry and peak detection (tune these) ----
const float SURFACE_GAP_CM   = 3.0f;    // gap between the sensor and the tyre surface (tread blocks)
const float GAP_TOL_CM       = 1.5f;    // surface may be this much nearer/farther than the gap
const float DEPTH_MAX_MM     = 30.0f;   // the server only accepts 0 - 30 mm
const float MIN_GROOVE_MM    = 1.0f;    // peaks lower than this are treated as noise
const int   PEAK_SEP_SAMPLES = 12;      // preferred spacing between the 5 chosen peaks (12 x 20 ms = 0.24 s)
const int   PEAK_EDGE_MARGIN = 5;       // ignore peaks this close to the start/end of the scan or to bad readings

// ---- Serial wave: 0 = off, 1 = Serial Plotter (Tools > Serial Plotter), 2 = text wave in Serial Monitor
const uint8_t WAVE_MODE = 2;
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
constexpr uint32_t SAMPLE_INTERVAL_MS = 20;     // sensor updates about every 17-25 ms
constexpr int      MAX_SAMPLES        = 400;    // 400 x 20 ms = 8 s
constexpr int      MIN_VALID_SAMPLES  = 60;
constexpr int      TOP_N              = 5;      // exactly 5 groove depths + average are sent
constexpr int      MAX_PEAKS          = 120;
constexpr int      OPEN_HALF_WINDOW   = 30;     // rough surface-trend filter: grooves narrower than ~61 samples are removed from it
constexpr int      LAND_HALF_WINDOW   = 15;     // fine surface level = median of the flat tread within +/- this many samples
constexpr float    SENSOR_MIN_CM      = 4.0f;   // GP2Y0E02B datasheet range 4 - 50 cm

// readings outside this window are ignored (hand, floor, tyre edge ...)
const float WIN_MIN_CM = SURFACE_GAP_CM - GAP_TOL_CM;
const float WIN_MAX_CM = SURFACE_GAP_CM + GAP_TOL_CM + DEPTH_MAX_MM / 10.0f;

// ---------------------- Globals ----------------------
Adafruit_SSD1306 display(128, 64, &Wire, PIN_OLED_RST);
WiFiClient wifiClient;

bool    oledOk      = false;
bool    errorActive = false;
uint8_t sensorShift = 2;
char    topic[64];
String  clientId;
String  statusLine  = "";
char    ackTopic[64];
int     serverState = 0;          // 0 = no reply, 1 = accepted, 2 = rejected, 3 = other reply
char    serverMsg[200] = "";

float   rawCm[MAX_SAMPLES];       // raw sensor readings
float   filtCm[MAX_SAMPLES];      // after median-of-3 filter
float   depthMm[MAX_SAMPLES];     // filtered reading relative to the surface level
bool    validS[MAX_SAMPLES];      // reading inside the accepted window
float   baseCm[MAX_SAMPLES];      // slowly changing tyre-surface level (follows crown curvature / tilt)
float   erodedCm[MAX_SAMPLES];
float   base0Cm[MAX_SAMPLES];
bool    landS[MAX_SAMPLES];       // sample belongs to the flat tread (not a groove)
float   tmpSort[MAX_SAMPLES];
float   noiseMm = 0.3f;           // measured noise of the flat tread
float   thrHighMm = 1.0f, thrLowMm = 0.5f;
float   baselineCm  = 0;          // tread surface distance found in the last scan
float   smCm[MAX_SAMPLES];        // 5-sample moving average used for peak finding
int     peaksFound = 0;
int     pIdx[MAX_PEAKS];          // sample index of each peak
float   pDepth[MAX_PEAKS];        // depth of each peak (mm)
float   liveMinMm   = 0;
float   peakMinMm   = 1.0f;       // smallest depth accepted as a real peak in this scan
int     groovesFoundForMsg = 0;   // peaks found, for the OLED error message

// (declared up here because Arduino IDE 1.8 builds function prototypes before this point)
enum ScanResult { SCAN_OK, SCAN_SENSOR_FAIL, SCAN_NOT_ENOUGH, SCAN_BAD_HEIGHT, SCAN_FEW_PEAKS };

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
  snprintf(buf, sizeof(buf), "Time left: %.0fs", secLeft);
  oledCentered(buf, 36, 1);
  snprintf(buf, sizeof(buf), "Readings: %d", count);
  oledCentered(buf, 50, 1);
  display.display();
}

void showCompleted(float avg, const char* mqttStatus) {
  if (!oledOk) return;
  char val[12];
  snprintf(val, sizeof(val), "%.2f", avg);
  display.clearDisplay();
  display.setTextColor(SSD1306_WHITE);
  oledCentered("Completed", 0, 2);
  oledCentered("Average depth", 20, 1);
  uint8_t big = (strlen(val) <= 5) ? 3 : 2;         // big number + small " mm"
  int w1 = strlen(val) * 6 * big;
  int w2 = 3 * 6 * (big == 3 ? 2 : 1);
  int x0 = (128 - (w1 + w2)) / 2; if (x0 < 0) x0 = 0;
  display.setTextSize(big);
  display.setCursor(x0, big == 3 ? 30 : 32);
  display.print(val);
  display.setTextSize(big == 3 ? 2 : 1);
  display.setCursor(x0 + w1, big == 3 ? 38 : 40);
  display.print(" mm");
  oledCentered(mqttStatus, 56, 1);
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
// returns 0 = ok, -1 = I2C failure.  cm = distance in centimetres
int readDistanceCm(float &cm) {
  Wire.beginTransmission(SENSOR_ADDR);
  Wire.write(REG_DISTANCE);
  if (Wire.endTransmission() != 0) return -1;
  if (Wire.requestFrom((int)SENSOR_ADDR, 2) != 2) return -1;
  uint8_t hi = Wire.read();
  uint8_t lo = Wire.read();
  int raw = ((int)hi << 4) | (lo & 0x0F);
  cm = raw / 16.0f / (float)(1 << sensorShift);
  return 0;
}

bool i2cPresent(uint8_t addr) {
  Wire.beginTransmission(addr);
  return Wire.endTransmission() == 0;
}

// ======================= Network =======================
bool connectWiFi(uint32_t timeoutMs) {
  if (WiFi.status() == WL_CONNECTED) return true;
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);                 // no WiFi power-save: more reliable on a hotspot
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  uint32_t start = millis();
  while (WiFi.status() != WL_CONNECTED && (millis() - start) < timeoutMs) delay(250);
  return WiFi.status() == WL_CONNECTED;
}

// ---- Minimal MQTT 3.1.1 publisher (QoS 1: waits for the broker's PUBACK) ----
IPAddress brokerIP;
bool haveBrokerIP = false;

static bool writeAll(const uint8_t* d, size_t n) {
  return wifiClient.write(d, n) == n;
}

static bool resolveBroker() {                 // resolve once, remember the last good IP
  IPAddress ip;
  for (int i = 0; i < 3; i++) {
    if (WiFi.hostByName(BROKER_HOST, ip) == 1) { brokerIP = ip; haveBrokerIP = true; return true; }
    delay(300);
  }
  return haveBrokerIP;
}

// read one MQTT packet. returns the header byte, or -1 on timeout
static int readPacket(uint8_t* buf, size_t cap, size_t &len, uint32_t timeoutMs) {
  uint32_t t = millis();
  len = 0;
  auto waitByte = [&]() -> int {
    while (!wifiClient.available()) {
      if ((millis() - t) > timeoutMs) return -1;
      delay(2);
    }
    return wifiClient.read();
  };
  int hdr = waitByte();
  if (hdr < 0) return -1;
  int rl = 0, mult = 1;
  for (int k = 0; k < 4; k++) {                      // remaining length (1-4 bytes)
    int d = waitByte();
    if (d < 0) return -1;
    rl += (d & 127) * mult;
    if (!(d & 128)) break;
    mult *= 128;
  }
  for (int i = 0; i < rl; i++) {
    int b = waitByte();
    if (b < 0) return -1;
    if (len < cap) buf[len++] = (uint8_t)b;
  }
  return hdr;
}

bool mqttOpen() {
  wifiClient.stop();
  if (!resolveBroker()) { Serial.println("[MQTT] DNS lookup failed"); return false; }
  if (!wifiClient.connect(brokerIP, BROKER_PORT, 5000)) { Serial.println("[MQTT] TCP connect failed"); return false; }
  wifiClient.setNoDelay(true);

  uint8_t pkt[96]; size_t n = 0;
  size_t idLen = clientId.length();
  size_t rem = 10 + 2 + idLen;
  pkt[n++] = 0x10; pkt[n++] = (uint8_t)rem;          // CONNECT
  pkt[n++] = 0x00; pkt[n++] = 0x04;
  pkt[n++] = 'M';  pkt[n++] = 'Q'; pkt[n++] = 'T'; pkt[n++] = 'T';
  pkt[n++] = 0x04;                                   // MQTT 3.1.1
  pkt[n++] = 0x02;                                   // clean session
  pkt[n++] = 0x00; pkt[n++] = 0x3C;                  // keep-alive 60 s
  pkt[n++] = (uint8_t)(idLen >> 8); pkt[n++] = (uint8_t)(idLen & 0xFF);
  memcpy(pkt + n, clientId.c_str(), idLen); n += idLen;
  if (!writeAll(pkt, n)) { Serial.println("[MQTT] CONNECT write failed"); wifiClient.stop(); return false; }

  uint8_t b[8]; size_t len;
  int h = readPacket(b, sizeof(b), len, 5000);
  if (h != 0x20 || len < 2 || b[1] != 0x00) {
    Serial.printf("[MQTT] CONNECT failed (header 0x%02X)\n", h < 0 ? 0 : h);
    wifiClient.stop(); return false;
  }
  return true;
}

static bool mqttSubscribe(const char* t) {           // used to listen for the server reply (ack topic)
  size_t tl = strlen(t);
  uint8_t pkt[96]; size_t n = 0;
  pkt[n++] = 0x82; pkt[n++] = (uint8_t)(2 + 2 + tl + 1);
  pkt[n++] = 0x00; pkt[n++] = 0x01;                  // packet id 1
  pkt[n++] = (uint8_t)(tl >> 8); pkt[n++] = (uint8_t)(tl & 0xFF);
  memcpy(pkt + n, t, tl); n += tl;
  pkt[n++] = 0x00;                                   // QoS 0
  if (!writeAll(pkt, n)) return false;
  uint8_t b[8]; size_t len;
  return readPacket(b, sizeof(b), len, 3000) == 0x90;
}

// look for "success": true / false in the server's JSON reply. 1 = true, 2 = false, 0 = unknown
static int parseSuccess(const char* json) {
  const char* p = strstr(json, "\"success\"");
  if (!p) return 0;
  p = strchr(p, ':');
  if (!p) return 0;
  p++;
  while (*p == ' ') p++;
  if (strncmp(p, "true", 4) == 0)  return 1;
  if (strncmp(p, "false", 5) == 0) return 2;
  return 0;
}

// returns true when the broker confirmed the message (PUBACK).
// Also listens for the server's reply on the ack topic (serverState / serverMsg).
bool mqttPublishMsg(const char* t, const char* msg) {
  static uint16_t packetId = 0;
  if (++packetId == 0) packetId = 1;
  size_t tl = strlen(t), ml = strlen(msg);
  size_t rem = 2 + tl + 2 + ml;                      // topic + packet id + payload
  uint8_t hdr[5]; size_t h = 0;
  hdr[h++] = 0x32;                                   // PUBLISH, QoS 1
  size_t r = rem;
  do { uint8_t d = r % 128; r /= 128; if (r) d |= 0x80; hdr[h++] = d; } while (r);
  uint8_t tlen[2] = { (uint8_t)(tl >> 8), (uint8_t)(tl & 0xFF) };
  uint8_t pid[2]  = { (uint8_t)(packetId >> 8), (uint8_t)(packetId & 0xFF) };
  bool ok = writeAll(hdr, h) && writeAll(tlen, 2) && writeAll((const uint8_t*)t, tl) &&
            writeAll(pid, 2) && writeAll((const uint8_t*)msg, ml);
  wifiClient.flush();
  if (!ok) { Serial.println("[MQTT] PUBLISH write failed"); return false; }

  bool gotAck = false;
  serverState = 0;
  serverMsg[0] = 0;
  size_t ackLen = strlen(ackTopic);
  uint32_t start = millis();
  while ((millis() - start) < 9000 && !(gotAck && serverState != 0)) {
    uint8_t b[300]; size_t len;
    int ph = readPacket(b, sizeof(b), len, 4000);
    if (ph < 0) break;
    if (ph == 0x40 && len >= 2 && b[0] == pid[0] && b[1] == pid[1]) {
      gotAck = true;                                 // broker has the message
    } else if ((ph & 0xF0) == 0x30 && len >= 2) {    // a message on a topic we subscribed to
      size_t tl2 = ((size_t)b[0] << 8) | b[1];
      size_t off = 2 + tl2;
      if (ph & 0x06) off += 2;                       // QoS > 0 has a packet id
      if (off <= len && tl2 == ackLen && memcmp(b + 2, ackTopic, tl2) == 0) {
        size_t pl = len - off;
        if (pl > sizeof(serverMsg) - 1) pl = sizeof(serverMsg) - 1;
        memcpy(serverMsg, b + off, pl);
        serverMsg[pl] = 0;
        int sc = parseSuccess(serverMsg);
        serverState = (sc == 1) ? 1 : (sc == 2) ? 2 : 3;
      }
    }
  }
  if (!gotAck) Serial.println("[MQTT] no PUBACK from broker");
  return gotAck;
}

void mqttClose() {
  uint8_t d[2] = { 0xE0, 0x00 };                     // DISCONNECT
  wifiClient.write(d, 2);
  wifiClient.flush();
  delay(50);
  wifiClient.stop();
}

bool mqttTest() {
  if (!mqttOpen()) return false;
  mqttClose();
  return true;
}

bool publishResult(const float top[], float avg) {
  if (!connectWiFi(10000)) { Serial.println("[MQTT] WiFi not connected"); return false; }
  char msg[64];
  // 5 groove depths + average, "x.xx;x.xx;x.xx;x.xx;x.xx;avg" (same format as the Python test)
  snprintf(msg, sizeof(msg), "%.2f;%.2f;%.2f;%.2f;%.2f;%.2f",
           top[0], top[1], top[2], top[3], top[4], avg);
  bool ok = false;
  for (int attempt = 1; attempt <= 3 && !ok; attempt++) {
    Serial.printf("[MQTT] attempt %d  broker %s\n", attempt, brokerIP.toString().c_str());
    if (mqttOpen()) {
      if (!mqttSubscribe(ackTopic)) Serial.println("[MQTT] could not subscribe to the server reply topic");
      ok = mqttPublishMsg(topic, msg);
      mqttClose();
    }
    if (!ok) delay(700);
  }
  Serial.printf("[MQTT] %s -> %s : %s\n", topic, msg, ok ? "PUBACK received" : "FAILED");
  if (ok) {
    if (serverState == 0) Serial.println("[SERVER] no reply received");
    else Serial.printf("[SERVER] %s\n", serverMsg);
  }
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

// ======================= Signal processing =======================
static float med3(float a, float b, float c) {       // median of three
  float lo = a < b ? a : b, hi = a < b ? b : a;
  return c < lo ? lo : (c > hi ? hi : c);
}

static void sortAsc(float* a, int n) {
  for (int i = 1; i < n; i++) {
    float v = a[i]; int j = i - 1;
    while (j >= 0 && a[j] > v) { a[j + 1] = a[j]; j--; }
    a[j + 1] = v;
  }
}

static float medianOf(float* a, int n) {             // sorts a in place
  sortAsc(a, n);
  return (n & 1) ? a[n / 2] : 0.5f * (a[n / 2 - 1] + a[n / 2]);
}

// median-of-3 filter removes single-sample spikes but keeps the groove peaks
static void buildFiltered(int n) {
  for (int i = 0; i < n; i++) {
    if (!validS[i]) { filtCm[i] = rawCm[i]; continue; }
    bool lv = (i > 0 && validS[i - 1]);
    bool rv = (i < n - 1 && validS[i + 1]);
    if (lv && rv)  filtCm[i] = med3(rawCm[i - 1], rawCm[i], rawCm[i + 1]);
    else if (lv)   filtCm[i] = 0.5f * (rawCm[i - 1] + rawCm[i]);
    else if (rv)   filtCm[i] = 0.5f * (rawCm[i] + rawCm[i + 1]);
    else           filtCm[i] = rawCm[i];
  }
}

// The tyre surface changes slowly (crown curvature, tilt) while grooves are narrow peaks.
// Step 1: an "opening" of the trace (running minimum, then running maximum) removes the narrow
//         peaks and gives a rough surface level.
// Step 2: samples close to that level are the flat tread. The final surface level is the running
//         median of the flat tread only, so the grooves cannot pull it up.
static bool computeBaseline(int n) {
  const int HW = OPEN_HALF_WINDOW;
  int vc = 0;
  for (int i = 0; i < n; i++) if (validS[i]) vc++;
  if (vc < MIN_VALID_SAMPLES) return false;

  for (int i = 0; i < n; i++) {                       // erosion: running minimum of valid samples
    float m = 1e9f; bool any = false;
    for (int j = i - HW; j <= i + HW; j++) {
      if (j < 0 || j >= n || !validS[j]) continue;
      if (filtCm[j] < m) m = filtCm[j];
      any = true;
    }
    erodedCm[i] = any ? m : NAN;
  }
  for (int i = 0; i < n; i++) {                       // dilation: running maximum
    float m = -1e9f; bool any = false;
    for (int j = i - HW; j <= i + HW; j++) {
      if (j < 0 || j >= n) continue;
      float e = erodedCm[j];
      if (e != e) continue;                           // NAN
      if (e > m) m = e;
      any = true;
    }
    base0Cm[i] = any ? m : filtCm[i];
  }

  // which samples are flat tread? offset from the rough level, small = flat
  int m = 0;
  for (int i = 0; i < n; i++) if (validS[i]) tmpSort[m++] = filtCm[i] - base0Cm[i];
  sortAsc(tmpSort, m);
  float lowHalfMedian = tmpSort[m / 4];               // median of the lowest half = typical flat-tread offset
  float landLimit = 3.0f * lowHalfMedian + 0.03f;     // + 0.3 mm
  for (int i = 0; i < n; i++) landS[i] = validS[i] && (filtCm[i] - base0Cm[i]) < landLimit;

  // final surface level: running median of the flat tread
  for (int i = 0; i < n; i++) {
    int c = 0;
    for (int j = i - LAND_HALF_WINDOW; j <= i + LAND_HALF_WINDOW; j++)
      if (j >= 0 && j < n && landS[j]) tmpSort[c++] = filtCm[j];
    baseCm[i] = (c >= 5) ? medianOf(tmpSort, c) : NAN;
  }
  for (int i = 0; i < n; i++) {                       // fill gaps (wide grooves) by straight lines
    if (baseCm[i] == baseCm[i]) continue;
    int l = i - 1, r = i + 1;
    while (l >= 0 && baseCm[l] != baseCm[l]) l--;
    while (r < n && baseCm[r] != baseCm[r]) r++;
    if (l >= 0 && r < n) {
      float t = (float)(i - l) / (float)(r - l);
      baseCm[i] = baseCm[l] + (baseCm[r] - baseCm[l]) * t;
    } else if (l >= 0) baseCm[i] = baseCm[l];
    else if (r < n)    baseCm[i] = baseCm[r];
    else               baseCm[i] = base0Cm[i];
  }
  // the filled gaps use their (already final) neighbours, so a second pass is not needed

  m = 0;                                              // surface distance (used for the height check)
  for (int i = 0; i < n; i++) if (validS[i]) tmpSort[m++] = baseCm[i];
  baselineCm = medianOf(tmpSort, m);

  int lc = 0;                                         // depth profile + noise level of the flat tread
  for (int i = 0; i < n; i++) {
    float d = (filtCm[i] - baseCm[i]) * 10.0f;
    depthMm[i] = (validS[i] && d > 0) ? d : 0;
    if (landS[i]) tmpSort[lc++] = fabsf(d);
  }
  noiseMm   = (lc >= 10) ? 1.4826f * medianOf(tmpSort, lc) : 0.3f;
  thrHighMm = fmaxf(MIN_GROOVE_MM, 4.0f * noiseMm);   // a groove must stand out clearly above the noise
  thrLowMm  = 0.5f * thrHighMm;
  return true;
}

// Peak finding. A peak = a local maximum of the (lightly smoothed) depth wave that stands clearly
// above the noise. Depth is measured against the surface level of the tread beside it.
static void smoothTrace(int n) {                      // 5-sample moving average
  for (int i = 0; i < n; i++) {
    if (!validS[i]) { smCm[i] = NAN; continue; }
    float sum = 0; int cnt = 0;
    for (int j = i - 2; j <= i + 2; j++)
      if (j >= 0 && j < n && validS[j]) { sum += filtCm[j]; cnt++; }
    smCm[i] = (cnt >= 3) ? sum / cnt : NAN;
  }
}

// depth (mm) of sample i if it can be used as a peak, otherwise -1
static float usableDepth(int i, int n) {
  if (i < PEAK_EDGE_MARGIN || i >= n - PEAK_EDGE_MARGIN) return -1;
  if (smCm[i] != smCm[i]) return -1;
  for (int j = i - PEAK_EDGE_MARGIN; j <= i + PEAK_EDGE_MARGIN; j++)   // next to bad readings (tyre edge, hand ...)
    if (!validS[j]) return -1;
  float d = (smCm[i] - baseCm[i]) * 10.0f;
  return (d >= peakMinMm && d <= DEPTH_MAX_MM) ? d : -1;
}

static void findPeaks(int n) {
  peaksFound = 0;
  smoothTrace(n);
  peakMinMm = thrHighMm;                              // first pass: everything clearly above the noise
  float deepest = 0;
  for (int i = PEAK_EDGE_MARGIN; i < n - PEAK_EDGE_MARGIN; i++) {
    float d = usableDepth(i, n);
    if (d > deepest) deepest = d;
  }
  if (0.30f * deepest > peakMinMm) peakMinMm = 0.30f * deepest;   // ignore tiny bumps next to deep grooves
  for (int i = PEAK_EDGE_MARGIN; i < n - PEAK_EDGE_MARGIN && peaksFound < MAX_PEAKS; i++) {
    float d = usableDepth(i, n);
    if (d < 0) continue;
    bool isMax = true;                                // local maximum (a flat top counts once)
    for (int k = 1; k <= 2 && isMax; k++) {
      float l = smCm[i - k], r = smCm[i + k];
      if (l == l && l > smCm[i])  isMax = false;
      if (r == r && r >= smCm[i]) isMax = false;
    }
    if (!isMax) continue;
    pIdx[peaksFound]   = i;
    pDepth[peaksFound] = d;
    peaksFound++;
  }
}

// Pick the best TOP_N peaks, whatever the number of grooves:
//   1. the highest peaks that are well apart (normally one per groove),
//   2. if the tyre has fewer grooves: the next best peaks with a smaller spacing,
//   3. if that is still not enough: the next highest points on the deepest grooves.
// Returns how many were picked; top[] is filled (in order across the tyre) when it is TOP_N.
static int pickTopPeaks(float top[TOP_N], int n) {
  bool taken[MAX_PEAKS];
  for (int p = 0; p < MAX_PEAKS; p++) taken[p] = false;
  int selIdx[TOP_N]; float selD[TOP_N]; int ns = 0;

  int seps[3] = { PEAK_SEP_SAMPLES, PEAK_SEP_SAMPLES / 2, 2 };
  for (int t = 0; t < 3 && ns < TOP_N; t++) {
    int sep = seps[t] < 2 ? 2 : seps[t];
    while (ns < TOP_N) {
      int best = -1;
      for (int p = 0; p < peaksFound; p++) {
        if (taken[p]) continue;
        bool ok = true;
        for (int q = 0; q < ns; q++) if (abs(pIdx[p] - selIdx[q]) < sep) { ok = false; break; }
        if (!ok) continue;
        if (best < 0 || pDepth[p] > pDepth[best]) best = p;
      }
      if (best < 0) break;
      taken[best] = true;
      selIdx[ns] = pIdx[best]; selD[ns] = pDepth[best]; ns++;
    }
  }
  for (int sep = 3; sep >= 1 && ns < TOP_N; sep -= 2) {          // step 3: highest remaining points
    while (ns < TOP_N) {
      int bi = -1; float bd = -1;
      for (int i = 0; i < n; i++) {
        float d = usableDepth(i, n);
        if (d < 0) continue;
        bool ok = true;
        for (int q = 0; q < ns; q++) if (abs(i - selIdx[q]) < sep) { ok = false; break; }
        if (ok && d > bd) { bd = d; bi = i; }
      }
      if (bi < 0) break;
      selIdx[ns] = bi; selD[ns] = bd; ns++;
    }
  }
  if (ns < TOP_N) return ns;

  int order[TOP_N];                                   // report in order across the tyre
  for (int k = 0; k < TOP_N; k++) order[k] = k;
  for (int i = 1; i < TOP_N; i++) {
    int v = order[i], j = i - 1;
    while (j >= 0 && selIdx[order[j]] > selIdx[v]) { order[j + 1] = order[j]; j--; }
    order[j + 1] = v;
  }
  for (int k = 0; k < TOP_N; k++) top[k] = roundf(selD[order[k]] * 100.0f) / 100.0f;
  return ns;
}

// ======================= Serial wave =======================
static void plotSample(int idx, float cm, bool valid) {
  if (WAVE_MODE == 0) return;
  float mm = cm * 10.0f;
  float fm = (idx >= 2) ? med3(rawCm[idx - 2], rawCm[idx - 1], rawCm[idx]) * 10.0f : mm;
  if (idx == 0 || fm < liveMinMm) liveMinMm = fm;
  if (WAVE_MODE == 1) {
    Serial.printf("raw_mm:%.2f,filtered_mm:%.2f\n", mm, fm);        // for Tools > Serial Plotter
  } else {
    int len = (int)((fm - liveMinMm) * 3.0f + 0.5f);                 // 3 characters per mm above the lowest point
    if (len < 0) len = 0;
    if (len > 70) len = 70;
    char bar[72];
    for (int i = 0; i < len; i++) bar[i] = '#';
    bar[len] = 0;
    Serial.printf("%6.2f mm |%s%s\n", fm, bar, valid ? "" : "   <-- outside window");
  }
}

// ======================= Scan =======================
ScanResult runScan(float top[TOP_N], float &avg) {
  int n = 0, i2cFail = 0, validCount = 0;
  uint32_t start = millis(), nextSample = start, lastDraw = 0;

  if (WAVE_MODE == 2) Serial.println("---------------- scan started: sweep the sensor across the tyre ----------------");
  digitalWrite(PIN_LED_BLUE, HIGH);        // blue ON while scanning
  showScanning(SCAN_DURATION_MS / 1000.0f, 0);
  while ((millis() - start) < SCAN_DURATION_MS && n < MAX_SAMPLES) {
    if (standbyBtn.pressed()) doReset();   // standby works during a scan too
    uint32_t now = millis();

    if ((int32_t)(now - nextSample) >= 0) {            // fixed 20 ms sampling grid
      nextSample += SAMPLE_INTERVAL_MS;
      if ((int32_t)(now - nextSample) > 0) nextSample = now + SAMPLE_INTERVAL_MS;
      float cm;
      if (readDistanceCm(cm) < 0) {
        i2cFail++;
        rawCm[n] = 0; validS[n] = false; n++;
      } else {
        rawCm[n] = cm;
        validS[n] = (cm >= WIN_MIN_CM && cm <= WIN_MAX_CM);
        if (validS[n]) validCount++;
        plotSample(n, cm, validS[n]);
        n++;
      }
    }
    if (now - lastDraw >= 1000) {                      // OLED updates are slow, so only once a second
      lastDraw = now;
      showScanning((SCAN_DURATION_MS - (now - start)) / 1000.0f, n);
    }
    delay(1);
  }
  digitalWrite(PIN_LED_BLUE, LOW);         // blue OFF when done
  if (WAVE_MODE == 2) Serial.println("---------------- scan finished ----------------");

  if (validCount < MIN_VALID_SAMPLES) return (i2cFail > n / 2) ? SCAN_SENSOR_FAIL : SCAN_NOT_ENOUGH;

  buildFiltered(n);
  if (!computeBaseline(n)) return SCAN_NOT_ENOUGH;
  if (fabsf(baselineCm - SURFACE_GAP_CM) > GAP_TOL_CM) return SCAN_BAD_HEIGHT;

  findPeaks(n);
  Serial.printf("[SCAN] samples %d (valid %d)  surface %.2f cm  noise %.2f mm  peaks found %d\n", n, validCount, baselineCm, noiseMm, peaksFound);
  int got = pickTopPeaks(top, n);
  if (got < TOP_N) { groovesFoundForMsg = got; return SCAN_FEW_PEAKS; }
  for (int k = 0; k < TOP_N; k++) Serial.printf("[SCAN]   peak %d : %.2f mm\n", k + 1, top[k]);
  float sum = 0;
  for (int k = 0; k < TOP_N; k++) sum += top[k];
  avg = roundf((sum / TOP_N) * 100.0f) / 100.0f;
  return SCAN_OK;
}

void handleScan() {
  clearError();
  float top[TOP_N], avg = 0;
  ScanResult r = runScan(top, avg);
  char l1[32], l2[32];

  if (r == SCAN_SENSOR_FAIL) {
    setError("Sensor read failed");
    showError("Sensor read failed", "Check wiring");
    return;
  }
  if (r == SCAN_NOT_ENOUGH) {
    setError("Not enough valid readings");
    snprintf(l2, sizeof(l2), "Window %.1f-%.1f cm", WIN_MIN_CM, WIN_MAX_CM);
    showError("Too few valid points", l2);
    return;
  }
  if (r == SCAN_BAD_HEIGHT) {
    setError("Surface distance not as expected");
    snprintf(l2, sizeof(l2), "Is %.1fcm, want %.1f", baselineCm, SURFACE_GAP_CM);
    showError("Sensor height wrong", l2);
    return;
  }
  if (r == SCAN_FEW_PEAKS) {
    setError("Fewer than 5 peaks found");
    snprintf(l1, sizeof(l1), "Only %d peaks found", groovesFoundForMsg);
    showError(l1, "Need 5 - scan again");
    return;
  }

  Serial.printf("[SCAN] 5 peak depths: %.2f %.2f %.2f %.2f %.2f  average: %.2f mm\n",
                top[0], top[1], top[2], top[3], top[4], avg);
  showCompleted(avg, "Sending...");
  bool sent = publishResult(top, avg);

  const char* status;
  if (!sent)                  { setError("MQTT send failed");        status = "MQTT: FAILED"; }
  else if (serverState == 2)  { setError("Server rejected reading"); status = "Server: REJECTED"; }
  else if (serverState == 1)  { status = "Server: accepted"; }
  else                        { status = "MQTT: sent"; }          // sent, no (or unknown) server reply
  showCompleted(avg, status);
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
  Serial.printf("[CFG] surface gap %.1f cm +/- %.1f, accepted window %.1f - %.1f cm, wave mode %d\n",
                SURFACE_GAP_CM, GAP_TOL_CM, WIN_MIN_CM, WIN_MAX_CM, WAVE_MODE);
  if (SURFACE_GAP_CM < SENSOR_MIN_CM)
    Serial.println("[WARN] the gap is below the sensor's 4 cm minimum range: readings may be unreliable, mount it 5 cm or more above the tyre");

  // network
  char idbuf[40];
  snprintf(topic, sizeof(topic), "%s/ESP_%03d/measurement", TOPIC_PREFIX, DEVICE_NUMBER);
  snprintf(ackTopic, sizeof(ackTopic), "%s/ESP_%03d/ack", TOPIC_PREFIX, DEVICE_NUMBER);
  snprintf(idbuf, sizeof(idbuf), "ESP_%03d-%08X", DEVICE_NUMBER, (uint32_t)ESP.getEfuseMac());
  clientId = idbuf;

  statusLine = "WiFi connecting...";
  showPowerOn();
  if (connectWiFi(15000)) {
    statusLine = "WiFi OK, MQTT...";
    showPowerOn();
    bool mqttOk = mqttTest();
    statusLine = mqttOk ? "WiFi OK | MQTT OK" : "WiFi OK | MQTT FAIL";
    if (!mqttOk) setError("MQTT connect failed");
  } else {
    statusLine = "WiFi FAILED";
    setError("WiFi connect failed");
  }
  showPowerOn();
  Serial.printf("[BOOT] Device ESP_%03d, topic: %s\n", DEVICE_NUMBER, topic);
}

void loop() {
  if (standbyBtn.pressed()) doReset();
  if (scanBtn.pressed())    handleScan();
}
