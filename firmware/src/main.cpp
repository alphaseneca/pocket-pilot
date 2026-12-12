// Pocket Pilot firmware for the M5StickC Plus (v1.1).
//
// The stick is a battery-friendly "talk button":
//   * Hold button A (the big M5 button) to record, release to stop.
//     It also wakes the stick from deep sleep, so pressing it always works.
//   * Audio is recorded at 16 kHz, compressed 4:1 with IMA-ADPCM and saved
//     to flash first, so nothing is lost when the phone is out of reach.
//   * Saved clips are sent to the phone app over Bluetooth Low Energy and
//     deleted only after the phone confirms it has the whole clip.
//   * The phone sends back a short line of text (e.g. "To-do: fix the
//     garage light"), which is shown on the screen.
//   * Button B (the side button) shows battery, link status and the queue.
//   * After ~25 s of nothing happening the stick goes into deep sleep. If
//     clips are still waiting, it wakes every 15 minutes to try again.

#include <M5Unified.h>
#include <NimBLEDevice.h>
#include <LittleFS.h>
#include <Preferences.h>
#include <esp_sleep.h>
#include <time.h>
#include <vector>
#include <algorithm>

#include "adpcm.h"

// ---------------------------------------------------------------- settings
static constexpr uint32_t kSampleRate = 16000;
static constexpr size_t kMicChunk = 1600;               // 100 ms per buffer
static constexpr uint32_t kMaxRecordMs = 5 * 60 * 1000;  // 5 minutes
static constexpr uint32_t kMinRecordMs = 600;            // shorter = accidental press
static constexpr uint32_t kIdleSleepMs = 25000;          // stay awake this long when idle
static constexpr uint32_t kAfterSendAwakeMs = 20000;     // wait for the phone's reply
static constexpr uint64_t kRetryWakeUs = 15ULL * 60 * 1000000;  // retry sync every 15 min
static constexpr size_t kMinFreeBytes = 24 * 1024;       // stop recording near full flash
static constexpr uint8_t kScreenBrightness = 80;

// BLE protocol (must match the app: lib/ble/protocol.dart)
#define SVC_UUID "b5a10000-6a1b-4c8e-9d2f-1d5c0e7a1d00"
#define TX_UUID  "b5a10001-6a1b-4c8e-9d2f-1d5c0e7a1d00"  // stick -> phone (notify)
#define RX_UUID  "b5a10002-6a1b-4c8e-9d2f-1d5c0e7a1d00"  // phone -> stick (write)

enum : uint8_t {
  PKT_START = 0x01,  // u32 clipId, u32 totalBytes, u32 sampleRate, u32 recordedAtUnix
  PKT_DATA = 0x02,   // u32 offset, bytes...
  PKT_END = 0x03,    // u32 clipId
  PKT_INFO = 0x04,   // u8 battery%, u8 charging, u16 pendingClips
};
enum : uint8_t {
  CMD_ACK = 'A',     // u32 clipId, u32 nextOffset   (phone has everything before nextOffset)
  CMD_DONE = 'D',    // u32 clipId                   (phone saved it, stick may delete)
  CMD_TIME = 'T',    // u32 unix seconds (UTC)
  CMD_STATUS = 'S',  // utf-8 text to show on screen
};

static constexpr size_t kWindowChunks = 12;  // unacknowledged packets allowed in flight
static constexpr uint32_t kAckTimeoutMs = 1500;

// ---------------------------------------------------------------- state
RTC_DATA_ATTR static uint32_t rtcBootCount = 0;

static Preferences prefs;
static NimBLEServer* bleServer = nullptr;
static NimBLECharacteristic* txChar = nullptr;

static volatile bool bleConnected = false;
static volatile uint16_t bleConnHandle = 0;
static volatile uint16_t blePeerMtu = 23;

// Values written by the BLE task, read by the main loop.
static portMUX_TYPE rxMux = portMUX_INITIALIZER_UNLOCKED;
static volatile uint32_t ackClipId = 0, ackOffset = 0;
static volatile bool ackFresh = false;
static volatile uint32_t doneClipId = 0;
static volatile bool doneFresh = false;
static volatile uint32_t pendingTimeSet = 0;
static String pendingStatus;
static volatile bool statusFresh = false;

static uint32_t awakeUntil = 0;
static uint32_t screenOffAt = 0;
static bool screenOn = false;

static inline void putU32(uint8_t* p, uint32_t v) { p[0] = v; p[1] = v >> 8; p[2] = v >> 16; p[3] = v >> 24; }
static inline uint32_t getU32(const uint8_t* p) { return p[0] | (p[1] << 8) | (p[2] << 16) | ((uint32_t)p[3] << 24); }

static void stayAwake(uint32_t ms) {
  uint32_t t = millis() + ms;
  if ((int32_t)(t - awakeUntil) > 0) awakeUntil = t;
}

// ---------------------------------------------------------------- display
static void screenWake(uint32_t forMs) {
  if (!screenOn) {
    M5.Display.wakeup();
    M5.Display.setBrightness(kScreenBrightness);
    screenOn = true;
  }
  uint32_t t = millis() + forMs;
  if ((int32_t)(t - screenOffAt) > 0) screenOffAt = t;
  stayAwake(forMs);
}

static void screenSleepIfDue() {
  if (screenOn && (int32_t)(millis() - screenOffAt) > 0) {
    M5.Display.setBrightness(0);
    M5.Display.sleep();
    screenOn = false;
  }
}

static void showMessage(const String& title, const String& body, uint16_t color, uint32_t forMs) {
  screenWake(forMs);
  auto& d = M5.Display;
  d.startWrite();
  d.fillScreen(TFT_BLACK);
  d.setTextColor(color, TFT_BLACK);
  d.setFont(&fonts::FreeSansBold12pt7b);
  d.setCursor(6, 6);
  d.print(title);
  d.setTextColor(TFT_WHITE, TFT_BLACK);
  d.setFont(&fonts::FreeSans9pt7b);
  d.setTextWrap(true, false);
  d.setCursor(6, 40);
  d.print(body);
  d.endWrite();
}

// ---------------------------------------------------------------- clip files
// Clips live in /c as "<id>_<recordedAtUnix>.adp".
struct ClipFile {
  uint32_t id;
  uint32_t recordedAt;
  String path;
};

static std::vector<ClipFile> listClips() {
  std::vector<ClipFile> out;
  File dir = LittleFS.open("/c");
  if (!dir) return out;
  for (File f = dir.openNextFile(); f; f = dir.openNextFile()) {
    String name = f.name();
    int slash = name.lastIndexOf('/');
    if (slash >= 0) name = name.substring(slash + 1);
    int us = name.indexOf('_');
    if (us > 0 && name.endsWith(".adp")) {
      ClipFile c;
      c.id = strtoul(name.substring(0, us).c_str(), nullptr, 10);
      c.recordedAt = strtoul(name.substring(us + 1).c_str(), nullptr, 10);
      c.path = String("/c/") + name;
      if (f.size() > 0) out.push_back(c);
    }
    f.close();
  }
  std::sort(out.begin(), out.end(), [](const ClipFile& a, const ClipFile& b) { return a.id < b.id; });
  return out;
}

static size_t flashFree() { return LittleFS.totalBytes() - LittleFS.usedBytes(); }

// ---------------------------------------------------------------- clock
static bool clockValid() { return prefs.getBool("clock", false); }

static uint32_t nowUnix() {
  if (!clockValid()) return 0;
  auto dt = M5.Rtc.getDateTime();
  struct tm t = {};
  t.tm_year = dt.date.year - 1900;
  t.tm_mon = dt.date.month - 1;
  t.tm_mday = dt.date.date;
  t.tm_hour = dt.time.hours;
  t.tm_min = dt.time.minutes;
  t.tm_sec = dt.time.seconds;
  return (uint32_t)mktime(&t);  // TZ is UTC on the stick
}

static void setClock(uint32_t unix) {
  time_t tt = unix;
  struct tm t;
  gmtime_r(&tt, &t);
  M5.Rtc.setDateTime(&t);
  prefs.putBool("clock", true);
}

// ---------------------------------------------------------------- BLE
class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    bleConnHandle = desc->conn_handle;
    bleConnected = true;
    // Fast interval while connected (7.5-15 ms) so transfers finish quickly,
    // then the stick goes back to sleep. Supervision timeout 4 s.
    s->updateConnParams(desc->conn_handle, 6, 12, 0, 400);
  }
  void onDisconnect(NimBLEServer* s, ble_gap_conn_desc* desc) override {
    bleConnected = false;
    blePeerMtu = 23;
  }
  void onMTUChange(uint16_t mtu, ble_gap_conn_desc* desc) override { blePeerMtu = mtu; }
};

class RxCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c) override {
    NimBLEAttValue v = c->getValue();
    const uint8_t* p = v.data();
    size_t n = v.length();
    if (n < 1) return;
    switch (p[0]) {
      case CMD_ACK:
        if (n >= 9) {
          portENTER_CRITICAL(&rxMux);
          ackClipId = getU32(p + 1);
          ackOffset = getU32(p + 5);
          ackFresh = true;
          portEXIT_CRITICAL(&rxMux);
        }
        break;
      case CMD_DONE:
        if (n >= 5) { doneClipId = getU32(p + 1); doneFresh = true; }
        break;
      case CMD_TIME:
        if (n >= 5) pendingTimeSet = getU32(p + 1);
        break;
      case CMD_STATUS: {
        String s;
        for (size_t i = 1; i < n && i < 200; i++) s += (char)p[i];
        portENTER_CRITICAL(&rxMux);
        pendingStatus = s;
        statusFresh = true;
        portEXIT_CRITICAL(&rxMux);
        break;
      }
    }
  }
};

static void bleInit() {
  NimBLEDevice::init("PocketPilot");
  NimBLEDevice::setPower(ESP_PWR_LVL_P3);
  NimBLEDevice::setMTU(247);
  bleServer = NimBLEDevice::createServer();
  bleServer->setCallbacks(new ServerCallbacks());
  NimBLEService* svc = bleServer->createService(SVC_UUID);
  txChar = svc->createCharacteristic(TX_UUID, NIMBLE_PROPERTY::NOTIFY);
  NimBLECharacteristic* rx =
      svc->createCharacteristic(RX_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_NR);
  rx->setCallbacks(new RxCallbacks());
  svc->start();
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(SVC_UUID);
  adv->setScanResponse(true);
  adv->setMinInterval(32);  // 20 ms: the phone finds us within a second or two
  adv->setMaxInterval(48);  // 30 ms
  adv->start();
  bleServer->advertiseOnDisconnect(true);
}

static bool bleReady() { return bleConnected && txChar && txChar->getSubscribedCount() > 0; }

static void sendInfo() {
  if (!bleReady()) return;
  uint8_t pkt[5];
  pkt[0] = PKT_INFO;
  pkt[1] = (uint8_t)std::max<int32_t>(0, M5.Power.getBatteryLevel());
  pkt[2] = M5.Power.isCharging() == m5::Power_Class::is_charging ? 1 : 0;
  uint16_t pending = (uint16_t)listClips().size();
  pkt[3] = pending & 0xff;
  pkt[4] = pending >> 8;
  txChar->notify(pkt, sizeof(pkt));
}

// Handles things the phone sent that must run on the main task.
static void serviceInbox() {
  if (pendingTimeSet) {
    setClock(pendingTimeSet);
    pendingTimeSet = 0;
    sendInfo();  // the phone sets the time right after connecting
  }
  if (statusFresh) {
    String s;
    portENTER_CRITICAL(&rxMux);
    s = pendingStatus;
    statusFresh = false;
    portEXIT_CRITICAL(&rxMux);
    int bar = s.indexOf('|');  // "Title|details" puts the title in big letters
    if (bar > 0) showMessage(s.substring(0, bar), s.substring(bar + 1), TFT_GREENYELLOW, 6000);
    else showMessage("Saved", s, TFT_GREENYELLOW, 6000);
  }
}

// Sends one clip. Returns true when the phone confirmed it (file deleted).
static bool sendClip(const ClipFile& clip) {
  File f = LittleFS.open(clip.path, "r");
  if (!f) return false;
  const uint32_t total = f.size();
  const size_t chunk = std::max<int>(20, std::min<int>(blePeerMtu, 247) - 3 - 5);
  std::vector<uint8_t> pkt(chunk + 5);

  auto sendStart = [&]() {
    uint8_t s[17];
    s[0] = PKT_START;
    putU32(s + 1, clip.id);
    putU32(s + 5, total);
    putU32(s + 9, kSampleRate);
    putU32(s + 13, clip.recordedAt);
    txChar->notify(s, sizeof(s));
  };

  ackFresh = false;
  doneFresh = false;
  sendStart();
  uint32_t acked = 0, sent = 0;
  uint32_t lastProgress = millis();
  bool endSent = false;

  while (true) {
    M5.update();
    serviceInbox();
    if (!bleReady()) { f.close(); return false; }
    if (M5.BtnA.isPressed()) { f.close(); return false; }  // user wants to record: pause

    if (ackFresh) {
      portENTER_CRITICAL(&rxMux);
      uint32_t id = ackClipId, off = ackOffset;
      ackFresh = false;
      portEXIT_CRITICAL(&rxMux);
      if (id == clip.id && off <= total) {
        if (off > acked) lastProgress = millis();
        acked = off;
        if (sent < acked || off < sent) sent = off;  // the phone missed something: go back
      }
    }
    if (doneFresh && doneClipId == clip.id) {
      f.close();
      LittleFS.remove(clip.path);
      return true;
    }

    // Keep a window of packets in flight.
    while (sent < total && sent - acked < kWindowChunks * chunk) {
      size_t n = std::min<size_t>(chunk, total - sent);
      f.seek(sent);
      f.read(pkt.data() + 5, n);
      pkt[0] = PKT_DATA;
      putU32(pkt.data() + 1, sent);
      txChar->notify(pkt.data(), n + 5);
      sent += n;
    }
    if (acked >= total && !endSent) {
      uint8_t e[5];
      e[0] = PKT_END;
      putU32(e + 1, clip.id);
      txChar->notify(e, sizeof(e));
      endSent = true;
      lastProgress = millis();
    }
    if (millis() - lastProgress > kAckTimeoutMs) {
      // Nothing heard: restart from the last confirmed byte.
      if (millis() - lastProgress > 15000) { f.close(); return false; }
      sendStart();
      sent = acked;
      endSent = false;
      lastProgress = millis() - kAckTimeoutMs / 2;
    }
    delay(2);
  }
}

static void syncPendingClips() {
  if (!bleReady()) return;
  auto clips = listClips();
  for (auto& c : clips) {
    if (!bleReady() || M5.BtnA.isPressed()) return;
    if (sendClip(c)) stayAwake(kAfterSendAwakeMs);
  }
}

// ---------------------------------------------------------------- recording
static int16_t micBuf[3][kMicChunk];
static uint8_t encBuf[kMicChunk / 2];

struct Recorder {
  File file;
  adpcm::Encoder enc;
  int32_t hpPrevIn = 0, hpPrevOut = 0;
  int16_t peak = 0;

  void process(int16_t* s, size_t n) {
    // Remove the microphone's DC offset (simple high-pass filter).
    for (size_t i = 0; i < n; i++) {
      int32_t x = s[i];
      int32_t y = x - hpPrevIn + ((hpPrevOut * 252) >> 8);
      hpPrevIn = x;
      hpPrevOut = y;
      if (y > 32767) y = 32767;
      if (y < -32768) y = -32768;
      s[i] = (int16_t)y;
      int16_t a = y < 0 ? -y : y;
      if (a > peak) peak = a;
    }
    size_t bytes = enc.encode(s, n, encBuf);
    file.write(encBuf, bytes);
  }
};

static void drawRecording(uint32_t elapsedMs, int16_t peak, bool queuedOnly) {
  auto& d = M5.Display;
  d.startWrite();
  d.fillScreen(TFT_BLACK);
  d.fillCircle(18, 22, 9, TFT_RED);
  d.setTextColor(TFT_WHITE, TFT_BLACK);
  d.setFont(&fonts::FreeSansBold12pt7b);
  d.setCursor(36, 10);
  uint32_t s = elapsedMs / 1000;
  d.printf("REC  %lu:%02lu", (unsigned long)(s / 60), (unsigned long)(s % 60));
  int w = std::min<int>(228, (int)peak * 228 / 12000);
  d.fillRect(6, 60, 228, 14, TFT_DARKGREY);
  d.fillRect(6, 60, w, 14, peak > 30000 ? TFT_ORANGE : TFT_GREEN);
  d.setFont(&fonts::FreeSans9pt7b);
  d.setCursor(6, 96);
  d.print(bleConnected ? "Phone connected" : (queuedOnly ? "Saving on stick" : "Looking for phone..."));
  d.endWrite();
}

static void recordClip() {
  if (flashFree() < kMinFreeBytes) {
    showMessage("Memory full", "Open the app near the stick to sync.", TFT_ORANGE, 4000);
    return;
  }
  uint32_t id = prefs.getUInt("nextId", 1);
  prefs.putUInt("nextId", id + 1);
  uint32_t when = nowUnix();
  String path = String("/c/") + id + "_" + when + ".adp";

  Recorder rec;
  rec.file = LittleFS.open(path, "w", true);
  if (!rec.file) {
    showMessage("Error", "Could not save the recording.", TFT_RED, 4000);
    return;
  }

  screenWake(60000);
  M5.Mic.begin();
  const uint32_t start = millis();
  // Two requests queued at all times so there are no gaps in the audio.
  M5.Mic.record(micBuf[0], kMicChunk, kSampleRate);
  M5.Mic.record(micBuf[1], kMicChunk, kSampleRate);
  size_t n = 2;
  uint32_t lastDraw = 0;
  bool full = false;

  while (true) {
    M5.update();
    if (!M5.BtnA.isPressed()) break;
    uint32_t elapsed = millis() - start;
    if (elapsed > kMaxRecordMs) break;
    if (flashFree() < kMinFreeBytes / 2) { full = true; break; }

    M5.Mic.record(micBuf[n % 3], kMicChunk, kSampleRate);  // waits for a free slot
    rec.process(micBuf[(n - 2) % 3], kMicChunk);           // that buffer is complete now
    n++;

    if (millis() - lastDraw > 150) {
      drawRecording(elapsed, rec.peak, false);
      rec.peak = 0;
      lastDraw = millis();
      screenWake(60000);
    }
  }
  // Collect the two requests still in flight.
  while (M5.Mic.isRecording()) delay(1);
  rec.process(micBuf[(n - 2) % 3], kMicChunk);
  rec.process(micBuf[(n - 1) % 3], kMicChunk);
  M5.Mic.end();

  uint32_t duration = millis() - start;
  rec.file.close();
  if (duration < kMinRecordMs) {
    LittleFS.remove(path);
    showMessage("Too short", "Hold the button while you talk.", TFT_ORANGE, 2500);
    return;
  }
  String body = bleConnected ? "Sending to phone..." : "Saved on stick. It will sync when the phone is near.";
  if (full) body = "Memory is full. " + body;
  showMessage("Got it", body, TFT_CYAN, bleConnected ? 15000 : 4000);
  stayAwake(kAfterSendAwakeMs);
}

// ---------------------------------------------------------------- status / sleep
static void showStatus() {
  auto clips = listClips();
  String body;
  body += "Battery: " + String(M5.Power.getBatteryLevel()) + "%";
  if (M5.Power.isCharging() == m5::Power_Class::is_charging) body += " (charging)";
  body += "\nPhone: ";
  body += bleConnected ? "connected" : "not connected";
  body += "\nWaiting to sync: " + String(clips.size());
  body += "\nFree: " + String(flashFree() / 1024) + " KB";
  showMessage("Pocket Pilot", body, TFT_SKYBLUE, 5000);
}

static void goToSleep() {
  bool pending = !listClips().empty();
  M5.Display.setBrightness(0);
  M5.Display.sleep();
  NimBLEDevice::getAdvertising()->stop();
  // Wake when button A is pressed (GPIO37 goes low).
  esp_sleep_enable_ext0_wakeup(GPIO_NUM_37, 0);
  if (pending) esp_sleep_enable_timer_wakeup(kRetryWakeUs);
  esp_deep_sleep_start();
}

// ---------------------------------------------------------------- main
// Settings live in the "pocketpilot" NVS namespace. Sticks flashed before the
// rename kept them under the old name: carry the clip counter over once, so new
// clip ids never repeat ones the phone already has (it drops repeats).
static void openPrefs() {
  prefs.begin("pocketpilot", false);
  if (prefs.isKey("nextId")) return;
  Preferences old;
  if (old.begin("ideastick", false)) {  // pre-rename namespace
    if (old.isKey("nextId")) prefs.putUInt("nextId", old.getUInt("nextId", 1));
    if (old.isKey("clock")) prefs.putBool("clock", old.getBool("clock", false));
    old.clear();
    old.end();
  }
}

void setup() {
  setCpuFrequencyMhz(80);  // plenty for BLE + ADPCM, saves power
  auto cfg = M5.config();
  cfg.output_power = false;
  M5.begin(cfg);
  rtcBootCount++;
  setenv("TZ", "UTC0", 1);
  tzset();

  const auto cause = esp_sleep_get_wakeup_cause();
  const bool timerWake = cause == ESP_SLEEP_WAKEUP_TIMER;

  M5.Display.setRotation(1);
  if (timerWake) {
    M5.Display.setBrightness(0);
    M5.Display.sleep();
  } else {
    M5.Display.setBrightness(kScreenBrightness);
    screenOn = true;
    screenOffAt = millis() + 2000;
    M5.Display.fillScreen(TFT_BLACK);
  }

  openPrefs();
  if (!LittleFS.begin(true)) {
    showMessage("Error", "Storage failed to start.", TFT_RED, 5000);
  }
  LittleFS.mkdir("/c");
  bleInit();

  stayAwake(timerWake ? 20000 : kIdleSleepMs);
  if (cause != ESP_SLEEP_WAKEUP_EXT0 && !timerWake) {
    showMessage("Pocket Pilot", "Hold the big button and talk.", TFT_SKYBLUE, 3000);
  }
}

void loop() {
  M5.update();
  serviceInbox();

  if (M5.BtnA.isPressed()) {
    recordClip();
    stayAwake(kIdleSleepMs);
  } else if (M5.BtnB.wasPressed()) {
    showStatus();
  }

  static bool wasReady = false;
  bool ready = bleReady();
  if (ready && !wasReady) stayAwake(5000);  // give the phone time to set the clock
  wasReady = ready;
  if (ready) syncPendingClips();

  screenSleepIfDue();
  if ((int32_t)(millis() - awakeUntil) > 0 && !M5.BtnA.isPressed()) goToSleep();
  delay(10);
}
