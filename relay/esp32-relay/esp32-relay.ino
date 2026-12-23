// Morning Print relay for ESP32 (Arduino core 3.x)
//
// Sits on your home WiFi next to the printer and does four things:
//   1. Every morning at PRINT_HOUR:PRINT_MINUTE it prints the morning paper.
//   2. It listens to your Telegram bot and prints what people send it:
//        text      -> a note
//        photo     -> the photo (with its caption)
//        /anything -> passed to the server as a command (/sudoku hard, /qr ..., /paper ...).
//                     As a photo's caption, the photo goes along too (e.g. a /ticket logo).
//                     The server decides which commands exist, so new ones need no reflashing.
//   3. BOOT button -> the morning paper, right now.
//   4. Proving Grounds (optional): prints the game's slips, which arrive through an MQTT broker
//      (EMQX Cloud Serverless). The game app never talks to this board and this board never
//      polls the app; the broker holds jobs while either side is asleep. Set MQTT_URI in
//      secrets.h to turn it on.
//
// Friends: anyone new who messages the bot is asked to wait, and you (the owner) get a
// message with /allow <id>. Friends can send notes, photos and every command except /paper
// and /todo (the server decides), printed with their name, up to FRIEND_PRINTS_PER_HOUR each.
// Owner commands: /allow <id>, /block <id>, /friends. The friends list survives reboots.
//
// How it stays healthy (the ESP32 has little memory, and every secure connection needs ~40 KB):
//   - Every print is downloaded to flash first and printed from there, with no other secure
//     connection open while it prints. A failed download prints nothing.
//   - The Telegram connection is kept open between messages instead of being rebuilt every
//     10 seconds, which over a day chopped the memory into pieces too small to use.
//   - It restarts itself when Telegram keeps failing, when memory gets too chopped up, and
//     every night at 04:30. Everything important (friends, Telegram position, printed jobs,
//     whether today's paper is done) is saved, so a restart loses nothing.
//   - The printer may pause for up to a minute mid-print. If a print still breaks off, the board
//     tells the sender and restarts, because the broken connection would block the next prints.
//   - A morning paper that fails partway is retried once after a clean restart, then it stops
//     and tells you, so a bad morning can't print metres of paper.
//
// Needs the ArduinoJson library (Library Manager -> "ArduinoJson" by Benoit Blanchon, v7).
// Arduino IDE: Tools > Partition Scheme > "Default 4MB with spiffs" (the default) for the flash.
// Copy secrets.example.h to secrets.h and fill it in before flashing.

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <Preferences.h>
#include <LittleFS.h>
#include <lwip/sockets.h>
// Telegram chat ids can be bigger than 32 bits. (No comment on the #define line itself:
// ArduinoJson pastes this value into a name, and a comment there breaks the build.)
#define ARDUINOJSON_USE_LONG_LONG 1
#include <ArduinoJson.h>
#include <time.h>
#include "secrets.h"
#include "mqtt_client.h"   // ESP-IDF's MQTT client, part of the ESP32 Arduino core 3.x

// Older secrets.h files don't have the MQTT settings: then the game printing is simply off.
#ifndef MQTT_URI
#define MQTT_URI ""
#endif
#ifndef MQTT_USERNAME
#define MQTT_USERNAME ""
#endif
#ifndef MQTT_PASSWORD
#define MQTT_PASSWORD ""
#endif
#ifndef MQTT_CLIENT_ID
#define MQTT_CLIENT_ID "morning-print-esp32"
#endif
#ifndef MQTT_TOPIC
#define MQTT_TOPIC "pg/print"
#endif

// ---------------------------------------------------------------- settings
const int PRINT_HOUR = 7;
const int PRINT_MINUTE = 0;
const int GIVE_UP_HOUR = 12;                     // if nothing printed by noon, skip that day
const int MAX_PAPER_TRIES = 2;                   // paper attempts that started printing, per day
const char* TZ_INFO = "<+03>-3";                 // Turkey: UTC+3 all year, no DST
const int BUTTON_PIN = 0;                        // BOOT button on most ESP32 dev boards
const unsigned long RETRY_EVERY_MS = 3UL * 60 * 1000;
// Long polling: Telegram holds each request open this long, so BOOT can take ~10 s to react.
const int TELEGRAM_WAIT_SECONDS = 10;
const int FRIEND_PRINTS_PER_HOUR = 5;
const char* OWNER_NAME = "Alaz";                 // how the bot refers to you when talking to friends

// Health: restart when the largest free block of memory is below this (a secure connection
// can't be opened anymore), when this many Telegram calls in a row fail, and every night.
const uint32_t LOW_MEMORY_RESTART = 22000;
const uint32_t PAPER_MEMORY_WANTED = 60000;      // restart first if the paper would start below this
const unsigned long PRINTER_PATIENCE_MS = 60000;  // how long the printer may pause mid-print
const int TELEGRAM_FAILURES_RESTART = 6;
const int DAILY_RESTART_HOUR = 4;
const int DAILY_RESTART_MINUTE = 30;
const unsigned long HEALTH_LOG_EVERY_MS = 10UL * 60 * 1000;

const char* JOB_FILE = "/job.bin";               // the print job being downloaded or printed
const char* GAME_DIR = "/game";                  // game slips waiting to print: <id>.job

Preferences prefs;
Preferences jobPrefs;                            // ids of game jobs already printed
bool haveFlash = false;
unsigned long lastAttemptMs = 0;
unsigned long lastHealthMs = 0;
long long telegramOffset = 0;
int telegramFailures = 0;
volatile bool buttonPressed = false;
String lastError;
bool lastErrorIsForSender = false;              // true when the server explained what to fix
bool lastPrintStarted = false;                   // some of the last job reached the printer
bool restartSoon = false;                        // a print broke off: restart once the sender knows
String serverBase;                               // SERVER_URL without "/api/print-job"

// Friends and blocked people, stored as "\n<id>=<name>" entries.
String friends;
String blocked;

// People who asked to join since the last reboot (so you aren't asked twice).
struct Pending { String id; String name; };
Pending pending[8];
int pendingNext = 0;

// Prints per friend in the current hour.
struct Rate { String id; unsigned long windowStart; int count; };
Rate rates[16];

void IRAM_ATTR onButton() { buttonPressed = true; }

// Things defined further down that earlier code calls.
void telegramClose();
void telegramSend(const String& chatId, const String& text);
void startMqtt();
void stopMqtt();

// ---------------------------------------------------------------- helpers

void connectWifi() {
  if (WiFi.status() == WL_CONNECTED) return;
  Serial.printf("Connecting to %s", WIFI_SSID);
  WiFi.disconnect(true);   // drop a half-finished earlier attempt, or begin() can keep failing
  delay(100);
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);    // WiFi power saving makes long transfers stall; this board is plugged in
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  for (int i = 0; i < 30 && WiFi.status() != WL_CONNECTED; i++) {  // 15 s, then a fresh try
    delay(500);
    Serial.print('.');
  }
  if (WiFi.status() == WL_CONNECTED) {
    Serial.print(" connected, IP ");
    Serial.print(WiFi.localIP());
    Serial.printf(", signal %d dBm\n", WiFi.RSSI());  // below about -75 is weak
  } else {
    // 1 = network not found (out of range, or the router's 2.4 GHz is off), 4/6 = refused or
    // dropped (the router is busy, or still remembers this board's last connection), 0 = trying.
    Serial.printf(" failed (status %d), trying again shortly\n", (int) WiFi.status());
  }
}

String urlEncode(const String& s) {
  const char* hex = "0123456789ABCDEF";
  String out;
  out.reserve(s.length() * 2);
  for (size_t i = 0; i < s.length(); i++) {
    uint8_t c = (uint8_t) s[i];
    if (isalnum(c) || c == '-' || c == '_' || c == '.' || c == '~') {
      out += (char) c;
    } else {
      out += '%';
      out += hex[c >> 4];
      out += hex[c & 0x0F];
    }
  }
  return out;
}

String toText(long long v) {
  char buf[24];
  snprintf(buf, sizeof(buf), "%lld", v);
  return String(buf);
}

// --- the "\n<id>=<name>" lists

int listFind(const String& list, const String& id) {
  return list.indexOf("\n" + id + "=");
}

String listName(const String& list, const String& id) {
  int at = listFind(list, id);
  if (at < 0) return "";
  int start = list.indexOf('=', at) + 1;
  int end = list.indexOf('\n', start);
  return list.substring(start, end < 0 ? list.length() : end);
}

void listRemove(String& list, const String& id) {
  int at = listFind(list, id);
  if (at < 0) return;
  int end = list.indexOf('\n', at + 1);
  list.remove(at, (end < 0 ? list.length() : end) - at);
}

void listAdd(String& list, const String& id, String name) {
  name.replace("\n", " ");
  name.replace("=", " ");
  listRemove(list, id);
  list += "\n" + id + "=" + name;
}

void saveLists() {
  prefs.putString("friends", friends);
  prefs.putString("blocked", blocked);
}

String displayName(JsonObject from) {
  String name = from["first_name"] | "";
  if (name.length() == 0) name = from["username"] | "";
  if (name.length() == 0) name = "Someone";
  return name;
}

bool takePrintSlot(const String& id) {
  unsigned long now = millis();
  int slot = -1, oldest = 0;
  for (int i = 0; i < 16; i++) {
    if (rates[i].id == id) { slot = i; break; }
    if (rates[i].windowStart < rates[oldest].windowStart) oldest = i;
  }
  if (slot < 0) {
    slot = oldest;
    rates[slot] = {id, now, 0};
  }
  if (now - rates[slot].windowStart > 3600UL * 1000) {
    rates[slot].windowStart = now;
    rates[slot].count = 0;
  }
  if (rates[slot].count >= FRIEND_PRINTS_PER_HOUR) return false;
  rates[slot].count++;
  return true;
}

// ---------------------------------------------------------------- health

void logHealth(const char* when) {
  Serial.printf("Health (%s): free %u bytes, largest block %u bytes, lowest ever %u bytes, up %lu min\n", when,
                ESP.getFreeHeap(), ESP.getMaxAllocHeap(), ESP.getMinFreeHeap(), millis() / 60000);
}

// Everything important is saved in flash, so a restart loses nothing.
void restartNow(const char* why) {
  Serial.printf("Restarting: %s\n", why);
  logHealth("before restart");
  telegramClose();
  stopMqtt();
  delay(300);
  ESP.restart();
}

void healthCheck(struct tm* now) {
  if (millis() - lastHealthMs > HEALTH_LOG_EVERY_MS) {
    lastHealthMs = millis();
    logHealth("idle");
  }
  bool settled = millis() > 10UL * 60 * 1000;  // never restart in the first 10 minutes (no loops)
  if (settled && ESP.getMaxAllocHeap() < LOW_MEMORY_RESTART) {
    telegramClose();  // measure again without the Telegram connection's share
    if (ESP.getMaxAllocHeap() < LOW_MEMORY_RESTART) restartNow("memory is too chopped up");
  }
  if (settled && telegramFailures >= TELEGRAM_FAILURES_RESTART) restartNow("Telegram keeps failing");
  if (now != nullptr && now->tm_hour == DAILY_RESTART_HOUR && now->tm_min == DAILY_RESTART_MINUTE
      && millis() > 2UL * 3600 * 1000) {
    restartNow("nightly clean start");
  }
}

// ---------------------------------------------------------------- printing

// Reads and drops whatever the printer says (status bytes). Closing a connection with unread
// data resets it, which would throw away the end of the print. Returns false once it hung up.
bool drainPrinter(int fd) {
  uint8_t junk[32];
  int n;
  while ((n = recv(fd, junk, sizeof(junk), MSG_DONTWAIT)) > 0) {}
  return n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK);
}

// Sends everything, waiting while the printer is busy. Returns how many bytes it took.
// This talks to the socket directly because WiFiClient.write() in the ESP32 core gives up and
// closes the connection after 10 failed tries: 10 s of a busy printer, or an instant when
// memory is short for a moment. A full printer is also only asked again after 1.5, 3, 6, 12...
// seconds, so being patient really matters.
size_t sendToPrinter(int fd, const uint8_t* data, size_t length) {
  size_t sent = 0;
  unsigned long lastProgress = millis();
  while (sent < length) {
    int n = send(fd, data + sent, length - sent, MSG_DONTWAIT);
    if (n > 0) {
      sent += n;
      lastProgress = millis();
      continue;
    }
    int why = errno;
    bool busy = n == 0 || why == EAGAIN || why == EWOULDBLOCK || why == ENOMEM || why == ENOBUFS;
    if (!busy) {
      Serial.printf("Printer connection broke: %s\n", strerror(why));
      break;
    }
    if (millis() - lastProgress > PRINTER_PATIENCE_MS) break;
    drainPrinter(fd);
    delay(10);
  }
  return sent;
}

// Sends a file from flash to the printer.
bool printFile(const char* path) {
  lastPrintStarted = false;
  File file = LittleFS.open(path, "r");
  if (!file) {
    lastError = "the saved print job is missing";
    return false;
  }
  size_t total = file.size();
  WiFiClient printer;
  if (!printer.connect(PRINTER_IP, PRINTER_PORT, 5000)) {
    file.close();
    lastError = String("can't reach the printer at ") + PRINTER_IP + ", is it on?";
    return false;
  }
  int fd = printer.fd();
  unsigned long started = millis();
  static uint8_t buf[1024];  // only the main loop prints, so one shared buffer is enough
  bool ok = true;

  if (prefs.getBool("cutShort", false)) {
    // The last print broke off inside a picture, and the printer may still be waiting for the
    // rest of it. Finish it with white (a band is 72 x 128 bytes); otherwise zeros do nothing.
    memset(buf, 0, sizeof(buf));
    for (int i = 0; i < 9 && ok; i++) ok = sendToPrinter(fd, buf, sizeof(buf)) == sizeof(buf);
    if (ok) prefs.putBool("cutShort", false);
  }

  size_t sent = 0;
  while (ok && sent < total) {
    size_t n = file.read(buf, sizeof(buf));
    if (n == 0) break;
    size_t written = sendToPrinter(fd, buf, n);
    sent += written;
    if (sent > 0) lastPrintStarted = true;
    ok = written == n;
  }
  file.close();
  ok = ok && sent == total;

  if (ok) {
    // Say "that's all" and give the printer time to take the rest and hang up, so the next
    // print doesn't queue up behind this connection.
    shutdown(fd, SHUT_WR);
    unsigned long waiting = millis();
    while (millis() - waiting < 10000 && drainPrinter(fd)) delay(20);
  }
  printer.stop();

  Serial.printf("Printed %u/%u bytes in %lu s: %s\n", (unsigned) sent, (unsigned) total,
                (millis() - started) / 1000, ok ? "OK" : "INCOMPLETE");
  logHealth("after printing");
  if (!ok) {
    prefs.putBool("cutShort", true);
    // The unsent data keeps this connection half alive for minutes, and the printer serves one
    // connection at a time, so later prints would get stuck too. Only a restart clears it.
    restartSoon = true;
    lastError = "the printer stopped after " + String(sent / 1024) + " of " + String(total / 1024) +
                " KB (free memory: " + String(ESP.getFreeHeap() / 1024) +
                " KB). Is it out of paper, or is the cover open?";
  }
  return ok;
}

// Downloads a print job from the server into JOB_FILE.
bool downloadJob(const String& path, const String& body, bool post) {
  WiFiClientSecure tls;
  tls.setInsecure();  // skips certificate checks; see README "Security notes"
  HTTPClient http;
  http.setConnectTimeout(30000);
  http.setTimeout(60000);  // a sleeping free host can take a minute to wake up (65535 ms is the most it takes)
  if (!http.begin(tls, serverBase + path)) {
    lastError = "SERVER_URL in secrets.h looks wrong";
    return false;
  }
  http.addHeader("X-Brief-Token", BRIEF_TOKEN);
  const char* wanted[] = {"Content-Type"};
  http.collectHeaders(wanted, 1);

  Serial.printf("Requesting %s ... (largest free block %u bytes)\n", path.c_str(), ESP.getMaxAllocHeap());
  int code;
  if (post || body.length() > 0) {
    http.addHeader("Content-Type", "text/plain; charset=utf-8");
    code = http.POST(body);
  } else {
    code = http.GET();
  }
  if (code == 422) {
    // The server explains what's wrong (unknown command, bad link...): pass that on as is.
    lastError = http.getString();
    lastErrorIsForSender = lastError.length() > 0;
    if (!lastErrorIsForSender) lastError = "the server didn't understand that";
    http.end();
    return false;
  }
  if (code != 200) {
    lastError = code < 0 ? "couldn't reach the server (" + http.errorToString(code) + ")"
                         : "the server answered " + String(code);
    http.end();
    return false;
  }
  // A sleeping free host can answer with an HTML "starting up" page. Never print that.
  if (!http.header("Content-Type").startsWith("application/octet-stream")) {
    lastError = "the server is still waking up, try again in a minute";
    http.end();
    return false;
  }

  int total = http.getSize();
  File file = LittleFS.open(JOB_FILE, "w");
  if (!file) {
    lastError = "the ESP32 couldn't open its file storage";
    http.end();
    return false;
  }
  WiFiClient* stream = http.getStreamPtr();
  uint8_t buf[1024];
  int saved = 0;
  const char* why = "";
  unsigned long lastData = millis();
  while (total < 0 || saved < total) {
    size_t avail = stream->available();
    if (avail > 0) {
      size_t n = stream->readBytes(buf, avail < sizeof(buf) ? avail : sizeof(buf));
      if (file.write(buf, n) != n) { why = "the ESP32's storage is full"; break; }
      saved += n;
      lastData = millis();
    } else if (!stream->connected()) {
      why = "the server's connection closed";
      break;
    } else if (millis() - lastData > 30000) {
      why = "the server sent nothing for 30 s";
      break;
    } else {
      delay(2);
    }
  }
  file.close();
  http.end();
  if (total < 0 ? saved == 0 : saved != total) {
    Serial.printf("Downloaded %d/%d bytes: INCOMPLETE: %s\n", saved, total, why);
    lastError = "the download from the server was cut off, try again";
    return false;
  }
  Serial.printf("Downloaded %d bytes\n", saved);
  return true;
}

// Asks the server for a print job, saves it, then prints it. While this runs, the Telegram
// and game connections are closed, so the download and the printer get all the memory.
// paperDay > 0: the morning paper; restart first if memory is low (once that day).
bool printJob(const String& path, const String& body = "", bool post = false, int paperDay = 0) {
  lastError = "";
  lastErrorIsForSender = false;
  lastPrintStarted = false;
  if (!haveFlash) {
    lastError = "the ESP32 has no file storage (Arduino IDE: Tools > Partition Scheme > Default 4MB with spiffs)";
    return false;
  }
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) {
    lastError = "the relay has no WiFi";
    return false;
  }
  telegramClose();
  stopMqtt();
  bool ok = false;
  if (paperDay > 0 && ESP.getMaxAllocHeap() < PAPER_MEMORY_WANTED && prefs.getInt("memBootDay", 0) != paperDay) {
    prefs.putInt("memBootDay", paperDay);
    restartNow("memory is low, starting clean before the morning paper");
  }
  if (downloadJob(path, body, post)) ok = printFile(JOB_FILE);
  LittleFS.remove(JOB_FILE);
  startMqtt();
  return ok;
}

// ---------------------------------------------------------------- Proving Grounds (MQTT)
// Each job is a retained message on MQTT_TOPIC/<job id>: "PGJOB <id>\n" followed by
// ready-to-print ESC/POS bytes. Retained messages stay on the broker until deleted, so jobs
// sent while this board was off arrive as soon as it subscribes again.
// The MQTT task only saves each job to flash (GAME_DIR/<id>.job). The main loop prints the
// saved jobs, then deletes each from the broker (an empty retained message on its topic).
// A job can arrive twice, so the last 50 printed ids are remembered and repeats are skipped.

// Root certificates the broker's TLS certificate may chain up to: DigiCert Global Root G2
// and G3 (EMQX Cloud) and ISRG Root X1 (Let's Encrypt, used by many other brokers).
// The ESP32 trusts any of them, so switching brokers needs no new certificate.
static const char* BROKER_ROOTS = R"PEM(
-----BEGIN CERTIFICATE-----
MIIDjjCCAnagAwIBAgIQAzrx5qcRqaC7KGSxHQn65TANBgkqhkiG9w0BAQsFADBh
MQswCQYDVQQGEwJVUzEVMBMGA1UEChMMRGlnaUNlcnQgSW5jMRkwFwYDVQQLExB3
d3cuZGlnaWNlcnQuY29tMSAwHgYDVQQDExdEaWdpQ2VydCBHbG9iYWwgUm9vdCBH
MjAeFw0xMzA4MDExMjAwMDBaFw0zODAxMTUxMjAwMDBaMGExCzAJBgNVBAYTAlVT
MRUwEwYDVQQKEwxEaWdpQ2VydCBJbmMxGTAXBgNVBAsTEHd3dy5kaWdpY2VydC5j
b20xIDAeBgNVBAMTF0RpZ2lDZXJ0IEdsb2JhbCBSb290IEcyMIIBIjANBgkqhkiG
9w0BAQEFAAOCAQ8AMIIBCgKCAQEAuzfNNNx7a8myaJCtSnX/RrohCgiN9RlUyfuI
2/Ou8jqJkTx65qsGGmvPrC3oXgkkRLpimn7Wo6h+4FR1IAWsULecYxpsMNzaHxmx
1x7e/dfgy5SDN67sH0NO3Xss0r0upS/kqbitOtSZpLYl6ZtrAGCSYP9PIUkY92eQ
q2EGnI/yuum06ZIya7XzV+hdG82MHauVBJVJ8zUtluNJbd134/tJS7SsVQepj5Wz
tCO7TG1F8PapspUwtP1MVYwnSlcUfIKdzXOS0xZKBgyMUNGPHgm+F6HmIcr9g+UQ
vIOlCsRnKPZzFBQ9RnbDhxSJITRNrw9FDKZJobq7nMWxM4MphQIDAQABo0IwQDAP
BgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBhjAdBgNVHQ4EFgQUTiJUIBiV
5uNu5g/6+rkS7QYXjzkwDQYJKoZIhvcNAQELBQADggEBAGBnKJRvDkhj6zHd6mcY
1Yl9PMWLSn/pvtsrF9+wX3N3KjITOYFnQoQj8kVnNeyIv/iPsGEMNKSuIEyExtv4
NeF22d+mQrvHRAiGfzZ0JFrabA0UWTW98kndth/Jsw1HKj2ZL7tcu7XUIOGZX1NG
Fdtom/DzMNU+MeKNhJ7jitralj41E6Vf8PlwUHBHQRFXGU7Aj64GxJUTFy8bJZ91
8rGOmaFvE7FBcf6IKshPECBV1/MUReXgRPTqh5Uykw7+U0b6LJ3/iyK5S9kJRaTe
pLiaWN0bfVKfjllDiIGknibVb63dDcY3fe0Dkhvld1927jyNxF1WW6LZZm6zNTfl
MrY=
-----END CERTIFICATE-----
-----BEGIN CERTIFICATE-----
MIICPzCCAcWgAwIBAgIQBVVWvPJepDU1w6QP1atFcjAKBggqhkjOPQQDAzBhMQsw
CQYDVQQGEwJVUzEVMBMGA1UEChMMRGlnaUNlcnQgSW5jMRkwFwYDVQQLExB3d3cu
ZGlnaWNlcnQuY29tMSAwHgYDVQQDExdEaWdpQ2VydCBHbG9iYWwgUm9vdCBHMzAe
Fw0xMzA4MDExMjAwMDBaFw0zODAxMTUxMjAwMDBaMGExCzAJBgNVBAYTAlVTMRUw
EwYDVQQKEwxEaWdpQ2VydCBJbmMxGTAXBgNVBAsTEHd3dy5kaWdpY2VydC5jb20x
IDAeBgNVBAMTF0RpZ2lDZXJ0IEdsb2JhbCBSb290IEczMHYwEAYHKoZIzj0CAQYF
K4EEACIDYgAE3afZu4q4C/sLfyHS8L6+c/MzXRq8NOrexpu80JX28MzQC7phW1FG
fp4tn+6OYwwX7Adw9c+ELkCDnOg/QW07rdOkFFk2eJ0DQ+4QE2xy3q6Ip6FrtUPO
Z9wj/wMco+I+o0IwQDAPBgNVHRMBAf8EBTADAQH/MA4GA1UdDwEB/wQEAwIBhjAd
BgNVHQ4EFgQUs9tIpPmhxdiuNkHMEWNpYim8S8YwCgYIKoZIzj0EAwMDaAAwZQIx
AK288mw/EkrRLTnDCgmXc/SINoyIJ7vmiI1Qhadj+Z4y3maTD/HMsQmP3Wyr+mt/
oAIwOWZbwmSNuJ5Q3KjVSaLtx9zRSX8XAbjIho9OjIgrqJqpisXRAL34VOKa5Vt8
sycX
-----END CERTIFICATE-----
-----BEGIN CERTIFICATE-----
MIIFazCCA1OgAwIBAgIRAIIQz7DSQONZRGPgu2OCiwAwDQYJKoZIhvcNAQELBQAw
TzELMAkGA1UEBhMCVVMxKTAnBgNVBAoTIEludGVybmV0IFNlY3VyaXR5IFJlc2Vh
cmNoIEdyb3VwMRUwEwYDVQQDEwxJU1JHIFJvb3QgWDEwHhcNMTUwNjA0MTEwNDM4
WhcNMzUwNjA0MTEwNDM4WjBPMQswCQYDVQQGEwJVUzEpMCcGA1UEChMgSW50ZXJu
ZXQgU2VjdXJpdHkgUmVzZWFyY2ggR3JvdXAxFTATBgNVBAMTDElTUkcgUm9vdCBY
MTCCAiIwDQYJKoZIhvcNAQEBBQADggIPADCCAgoCggIBAK3oJHP0FDfzm54rVygc
h77ct984kIxuPOZXoHj3dcKi/vVqbvYATyjb3miGbESTtrFj/RQSa78f0uoxmyF+
0TM8ukj13Xnfs7j/EvEhmkvBioZxaUpmZmyPfjxwv60pIgbz5MDmgK7iS4+3mX6U
A5/TR5d8mUgjU+g4rk8Kb4Mu0UlXjIB0ttov0DiNewNwIRt18jA8+o+u3dpjq+sW
T8KOEUt+zwvo/7V3LvSye0rgTBIlDHCNAymg4VMk7BPZ7hm/ELNKjD+Jo2FR3qyH
B5T0Y3HsLuJvW5iB4YlcNHlsdu87kGJ55tukmi8mxdAQ4Q7e2RCOFvu396j3x+UC
B5iPNgiV5+I3lg02dZ77DnKxHZu8A/lJBdiB3QW0KtZB6awBdpUKD9jf1b0SHzUv
KBds0pjBqAlkd25HN7rOrFleaJ1/ctaJxQZBKT5ZPt0m9STJEadao0xAH0ahmbWn
OlFuhjuefXKnEgV4We0+UXgVCwOPjdAvBbI+e0ocS3MFEvzG6uBQE3xDk3SzynTn
jh8BCNAw1FtxNrQHusEwMFxIt4I7mKZ9YIqioymCzLq9gwQbooMDQaHWBfEbwrbw
qHyGO0aoSCqI3Haadr8faqU9GY/rOPNk3sgrDQoo//fb4hVC1CLQJ13hef4Y53CI
rU7m2Ys6xt0nUW7/vGT1M0NPAgMBAAGjQjBAMA4GA1UdDwEB/wQEAwIBBjAPBgNV
HRMBAf8EBTADAQH/MB0GA1UdDgQWBBR5tFnme7bl5AFzgAiIyBpY9umbbjANBgkq
hkiG9w0BAQsFAAOCAgEAVR9YqbyyqFDQDLHYGmkgJykIrGF1XIpu+ILlaS/V9lZL
ubhzEFnTIZd+50xx+7LSYK05qAvqFyFWhfFQDlnrzuBZ6brJFe+GnY+EgPbk6ZGQ
3BebYhtF8GaV0nxvwuo77x/Py9auJ/GpsMiu/X1+mvoiBOv/2X/qkSsisRcOj/KK
NFtY2PwByVS5uCbMiogziUwthDyC3+6WVwW6LLv3xLfHTjuCvjHIInNzktHCgKQ5
ORAzI4JMPJ+GslWYHb4phowim57iaztXOoJwTdwJx4nLCgdNbOhdjsnvzqvHu7Ur
TkXWStAmzOVyyghqpZXjFaH3pO3JLF+l+/+sKAIuvtd7u+Nxe5AW0wdeRlN8NwdC
jNPElpzVmbUq4JUagEiuTDkHzsxHpFKVK7q4+63SM1N95R1NbdWhscdCb+ZAJzVc
oyi3B43njTOQ5yOf+1CceWxG1bQVs5ZufpsMljq4Ui0/1lvh+wjChP4kqKOJ2qxq
4RgqsahDYVvTH9w7jXbyLeiNdd8XM2w9U/t7y0Ff/9yi0GE44Za4rF2LN9d11TPA
mRGunUHBcnWEvgJBQl9nJEiU0Zsnvgc/ubhPgXRR4Xq37Z0j4r7g1SgEEzwxA57d
emyPxgcYxn/eR44/KJ4EBs+lVDR3veyJm+kXQ99b21/+jh5Xos1AnX5iItreGCc=
-----END CERTIFICATE-----
)PEM";

esp_mqtt_client_handle_t mqtt = nullptr;

struct IncomingJob {
  bool active = false;      // inside a message
  bool skip = false;        // not ours, a repeat, or couldn't be saved
  bool headerDone = false;
  String topic;
  String header;
  String id;
  String partPath;
  File file;
  int expected = 0;
  int written = 0;
} job;

String gameJobPath(const String& id) {
  return String(GAME_DIR) + "/" + id + ".job";
}

bool jobSeen(const String& id) {
  String ids = "," + jobPrefs.getString("ids", "") + ",";
  return ids.indexOf("," + id + ",") >= 0;
}

void rememberJob(const String& id) {
  String ids = jobPrefs.getString("ids", "");
  ids = ids.length() > 0 ? ids + "," + id : id;
  int commas = 0;
  for (size_t i = 0; i < ids.length(); i++) if (ids[i] == ',') commas++;
  while (commas >= 50) {  // keep the newest 50
    ids = ids.substring(ids.indexOf(',') + 1);
    commas--;
  }
  jobPrefs.putString("ids", ids);
}

void dropPartialJob() {
  if (job.file) {
    job.file.close();
    LittleFS.remove(job.partPath);
  }
  job.active = false;
}

void onMqttData(esp_mqtt_event_handle_t e) {
  const uint8_t* data = (const uint8_t*) e->data;
  int len = e->data_len;
  if (e->current_data_offset == 0) {  // the first chunk of a new message
    dropPartialJob();
    job.active = true;
    job.skip = false;
    job.headerDone = false;
    job.topic = String(e->topic, e->topic_len);
    job.header = "";
    job.id = "";
    job.written = 0;
    job.expected = 0;
  }
  if (!job.active) return;

  int i = 0;
  if (!job.headerDone) {
    while (i < len && data[i] != '\n' && job.header.length() < 80) job.header += (char) data[i++];
    if (i < len && data[i] == '\n') {
      i++;
      job.headerDone = true;
      job.expected = e->total_data_len - (int) job.header.length() - 1;
      if (!job.header.startsWith("PGJOB ")) {
        job.skip = true;
      } else {
        job.id = job.header.substring(6);
        job.id.trim();
        if (jobSeen(job.id)) {
          // Printed before, but still on the broker: delete it there now.
          job.skip = true;
          esp_mqtt_client_enqueue(e->client, job.topic.c_str(), "", 0, 1, 1, true);
        } else if (!haveFlash || LittleFS.exists(gameJobPath(job.id))) {
          job.skip = true;  // already saved and waiting, or nowhere to save it
        } else {
          job.partPath = String(GAME_DIR) + "/" + job.id + ".part";
          job.file = LittleFS.open(job.partPath, "w");
          if (!job.file) job.skip = true;
        }
      }
    } else if (job.header.length() >= 80) {
      job.headerDone = true;
      job.skip = true;
    }
  }

  if (job.headerDone && !job.skip && i < len) {
    if (job.file.write(data + i, len - i) != (size_t) (len - i)) {
      Serial.printf("Game: no room to save job %s\n", job.id.c_str());
      dropPartialJob();
      return;
    }
    job.written += len - i;
  }

  if (e->current_data_offset + len >= e->total_data_len) {  // the last chunk
    if (job.headerDone && !job.skip && job.file) {
      job.file.close();
      if (job.written == job.expected && LittleFS.rename(job.partPath, gameJobPath(job.id))) {
        Serial.printf("Game: received job %s (%d bytes)\n", job.id.c_str(), job.written);
      } else {
        LittleFS.remove(job.partPath);
      }
    }
    job.active = false;
  }
}

void onMqtt(void* arg, esp_event_base_t base, int32_t eventId, void* eventData) {
  esp_mqtt_event_handle_t e = (esp_mqtt_event_handle_t) eventData;
  switch ((esp_mqtt_event_id_t) eventId) {
    case MQTT_EVENT_CONNECTED:
      Serial.println("Game: connected to the MQTT broker");
      esp_mqtt_client_subscribe_single(e->client, MQTT_TOPIC "/#", 1);
      break;
    case MQTT_EVENT_DISCONNECTED:
      Serial.println("Game: MQTT disconnected, retrying");
      dropPartialJob();
      break;
    case MQTT_EVENT_DATA:
      onMqttData(e);
      break;
    case MQTT_EVENT_ERROR:
      Serial.println("Game: MQTT error (check MQTT_URI, user and password in secrets.h)");
      break;
    default:
      break;
  }
}

void startMqtt() {
  if (mqtt != nullptr || strlen(MQTT_URI) == 0) return;
  esp_mqtt_client_config_t cfg = {};
  cfg.broker.address.uri = MQTT_URI;
  cfg.broker.verification.certificate = BROKER_ROOTS;
  cfg.credentials.username = MQTT_USERNAME;
  cfg.credentials.client_id = MQTT_CLIENT_ID;
  cfg.credentials.authentication.password = MQTT_PASSWORD;
  cfg.session.keepalive = 60;
  cfg.buffer.size = 2048;          // chunks go straight to flash, so a small buffer is enough
  cfg.buffer.out_size = 512;       // all it ever sends is tiny
  cfg.task.stack_size = 7168;
  cfg.network.reconnect_timeout_ms = 10000;
  mqtt = esp_mqtt_client_init(&cfg);
  esp_mqtt_client_register_event(mqtt, MQTT_EVENT_ANY, onMqtt, nullptr);
  esp_mqtt_client_start(mqtt);
}

// Closes the broker connection and frees all its memory (buffers, task, TLS).
void stopMqtt() {
  if (mqtt == nullptr) return;
  esp_mqtt_client_stop(mqtt);  // the MQTT task has stopped now, so job can be touched here
  dropPartialJob();
  esp_mqtt_client_destroy(mqtt);
  mqtt = nullptr;
}

// Prints one saved game slip per call (the oldest name first), from the main loop.
unsigned long gameRetryAt = 0;

void finishGameJob(const String& id, const String& path) {
  rememberJob(id);
  LittleFS.remove(path);
  if (mqtt != nullptr) {
    String topic = String(MQTT_TOPIC) + "/" + id;
    esp_mqtt_client_enqueue(mqtt, topic.c_str(), "", 0, 1, 1, true);  // delete it on the broker
  }
}

void printGameJobs() {
  if (!haveFlash || restartSoon || millis() < gameRetryAt) return;
  File dir = LittleFS.open(GAME_DIR);
  if (!dir || !dir.isDirectory()) return;
  String next;
  for (File f = dir.openNextFile(); f; f = dir.openNextFile()) {
    String name = f.name();
    f.close();
    if (name.endsWith(".job") && (next.length() == 0 || name < next)) next = name;
  }
  dir.close();
  if (next.length() == 0) return;

  String id = next.substring(0, next.length() - 4);
  String path = String(GAME_DIR) + "/" + next;
  telegramClose();  // more memory for the printer connection
  Serial.printf("Game: printing job %s\n", id.c_str());
  if (printFile(path.c_str())) {
    finishGameJob(id, path);
    prefs.remove("gameFailed");
    return;
  }
  if (!lastPrintStarted) {
    gameRetryAt = millis() + 2UL * 60 * 1000;  // printer unreachable: no paper used, keep trying
    return;
  }
  // Saved, because the board restarts after a broken print.
  if (prefs.getString("gameFailed", "") == id) {
    Serial.printf("Game: job %s failed partway twice, skipping it to save paper\n", id.c_str());
    finishGameJob(id, path);
    prefs.remove("gameFailed");
  } else {
    prefs.putString("gameFailed", id);
    gameRetryAt = millis() + 2UL * 60 * 1000;
  }
}

// ---------------------------------------------------------------- Telegram

// One connection to Telegram, kept open between calls. Rebuilding it every 10 seconds
// (8,000+ times a day) chopped the memory up until secure connections failed.
WiFiClientSecure tgTls;
HTTPClient tgHttp;
bool tgOpen = false;

void telegramClose() {
  if (tgOpen) tgHttp.end();
  tgTls.stop();
  tgOpen = false;
}

// Calls a Telegram API method. Returns the HTTP code; the answer goes into *out if given.
int telegramCall(const char* method, const String& query, const String& jsonBody, String* out, int timeoutMs) {
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) return -1;
  String path = String("/bot") + TELEGRAM_BOT_TOKEN + "/" + method + query;
  tgHttp.setConnectTimeout(15000);
  tgHttp.setTimeout(timeoutMs);
  // With reuse on, begin() and end() keep the TLS connection open between calls
  // (HTTPClient in the ESP32 core 3.x reconnects only when the server closed it).
  tgHttp.setReuse(true);
  if (!tgHttp.begin(tgTls, String("https://api.telegram.org") + path)) return -1;
  tgOpen = true;
  int code;
  if (jsonBody.length() > 0) {
    tgHttp.addHeader("Content-Type", "application/json");
    code = tgHttp.POST(jsonBody);
  } else {
    code = tgHttp.GET();
  }
  String answer = code > 0 ? tgHttp.getString() : String();  // read it all, so the connection can be reused
  tgHttp.end();
  if (code <= 0) {
    telegramClose();  // a broken connection: start fresh next time
    telegramFailures++;
  } else {
    telegramFailures = 0;
  }
  if (out != nullptr) *out = answer;
  return code;
}

void telegramSend(const String& chatId, const String& text) {
  JsonDocument doc;
  doc["chat_id"] = chatId;
  doc["text"] = text;
  String body;
  serializeJson(doc, body);
  int code = telegramCall("sendMessage", "", body, nullptr, 15000);
  if (code != 200) {
    Serial.printf("Couldn't send a Telegram reply: %d (largest free block %u bytes)\n", code, ESP.getMaxAllocHeap());
  }
}

const char* OWNER_HELP =
  "Send me anything and I'll print it:\n"
  "• text → a note\n"
  "• a photo → the photo (with its caption)\n"
  "• /paper → this morning's paper\n"
  "• /todo → a fresh to-do list\n\n"
  "Friends:\n"
  "• /friends → who can print\n"
  "• /allow <id> → let someone print\n"
  "• /block <id> → take it away";

String friendHelp() {
  return String("Send me a note or a photo and it prints on ") + OWNER_NAME + "'s printer, with your name on it.\n"
         "Commands like /sudoku, /fortune, /crossword, /qr, /stamp and /list work too. Send /help for the full list.";
}

// Fetches a short text from the server (used for /help). Returns "" if it can't.
String fetchText(const String& path) {
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) return "";
  telegramClose();  // two secure connections at once is the most this board can hold
  WiFiClientSecure tls;
  tls.setInsecure();
  HTTPClient http;
  http.setConnectTimeout(30000);
  http.setTimeout(60000);
  if (!http.begin(tls, serverBase + path)) return "";
  http.addHeader("X-Brief-Token", BRIEF_TOKEN);
  int code = http.GET();
  String out = code == 200 ? http.getString() : "";
  http.end();
  return out;
}

bool isOwner(const String& id) {
  return id == String(TELEGRAM_CHAT_ID);
}

void handleOwnerCommand(const String& chatId, const String& text) {
  if (text.startsWith("/friends")) {
    if (friends.length() == 0) {
      telegramSend(chatId, "No friends yet. When someone messages the bot, you'll get an /allow link here.");
      return;
    }
    String out = "Can print:";
    int at = 0;
    while ((at = friends.indexOf('\n', at)) >= 0) {
      int eq = friends.indexOf('=', at);
      int end = friends.indexOf('\n', at + 1);
      String id = friends.substring(at + 1, eq);
      String name = friends.substring(eq + 1, end < 0 ? friends.length() : end);
      out += "\n• " + name + " (/block " + id + ")";
      at = end < 0 ? friends.length() : end;
    }
    telegramSend(chatId, out);
    return;
  }

  bool allow = text.startsWith("/allow");
  String id = text.substring(6);  // "/allow" and "/block" are both 6 characters
  id.trim();
  if (id.length() == 0) {
    telegramSend(chatId, allow ? "Use it like this: /allow 123456789 (the id is in the request message)."
                               : "Use it like this: /block 123456789 (see /friends for ids).");
    return;
  }

  if (allow) {
    String name = "Friend";
    for (int i = 0; i < 8; i++) {
      if (pending[i].id == id) { name = pending[i].name; pending[i].id = ""; }
    }
    if (listName(friends, id).length() > 0) name = listName(friends, id);
    listRemove(blocked, id);
    listAdd(friends, id, name);
    saveLists();
    telegramSend(chatId, "✅ " + name + " can print now.");
    telegramSend(id, String("You're in! Send me a note or a photo and it prints on ") + OWNER_NAME +
                     "'s printer. Commands work too (/sudoku, /fortune, /qr...): send /help to see them all.");
  } else {
    String name = listName(friends, id);
    listRemove(friends, id);
    listAdd(blocked, id, name);
    saveLists();
    telegramSend(chatId, "🚫 " + (name.length() > 0 ? name : id) + " can't print anymore.");
  }
}

void handleStranger(const String& chatId, const String& name, const String& username) {
  if (String(TELEGRAM_CHAT_ID) == "0" || String(TELEGRAM_CHAT_ID).length() == 0) {
    telegramSend(chatId, "Setup: your chat id is " + chatId +
                         ". Put it in secrets.h as TELEGRAM_CHAT_ID and flash the ESP32 again.");
    return;
  }
  if (listFind(blocked, chatId) >= 0) {
    telegramSend(chatId, "Sorry, this printer isn't taking your messages.");
    return;
  }
  for (int i = 0; i < 8; i++) {
    if (pending[i].id == chatId) {
      telegramSend(chatId, "Still waiting for the owner to let you in.");
      return;
    }
  }
  pending[pendingNext] = {chatId, name};
  pendingNext = (pendingNext + 1) % 8;
  telegramSend(chatId, "Hi " + name + "! This printer belongs to " + OWNER_NAME +
                       ". I've asked them to let you in; you'll get a message here when they do.");
  String who = name + (username.length() > 0 ? " (@" + username + ")" : String(""));
  telegramSend(String(TELEGRAM_CHAT_ID), who + " wants to print.\nReply /allow " + chatId + " to let them.");
}

void handleMessage(JsonObject m) {
  String chatId = toText(m["chat"]["id"].as<long long>());
  String name = displayName(m["from"]);
  String username = m["from"]["username"] | "";
  bool owner = isOwner(chatId);
  bool friendOk = !owner && listFind(friends, chatId) >= 0;

  if (!owner && !friendOk) {
    handleStranger(chatId, name, username);
    Serial.printf("Message from unknown chat %s (%s)\n", chatId.c_str(), name.c_str());
    return;
  }
  if (friendOk) {
    listAdd(friends, chatId, name);  // keep the stored name up to date (saved on next change)
  }

  String text = m["text"] | "";
  String caption = m["caption"] | "";
  JsonArray photos = m["photo"].as<JsonArray>();
  String from = owner ? String("") : "&from=" + urlEncode(name);

  String path, body, what;
  String photoId = "";
  if (!photos.isNull() && photos.size() > 0) {
    // Telegram sends several sizes; the last one is the largest.
    photoId = photos[photos.size() - 1]["file_id"] | "";
    // A caption starting with "/" is a command with the photo attached (e.g. a /ticket logo).
    if (caption.startsWith("/")) text = caption;
  }

  if (photoId.length() > 0 && !text.startsWith("/")) {
    path = "/api/photo-job?fileId=" + urlEncode(photoId);
    if (caption.length() > 0) path += "&caption=" + urlEncode(caption);
    path += from;
    what = "photo";
  } else if (text.startsWith("/")) {
    // The command ends at the first space or line break ("/list\nmilk\neggs" works too).
    int space = -1;
    for (int i = 1; i < (int) text.length(); i++) {
      if (text[i] == ' ' || text[i] == '\n') { space = i; break; }
    }
    String command = text.substring(1, space < 0 ? text.length() : space);
    int at = command.indexOf('@');                 // "/sudoku@MyBot" in group chats
    if (at >= 0) command = command.substring(0, at);
    command.toLowerCase();
    String args = space < 0 ? String("") : text.substring(space + 1);

    if (owner && (command == "allow" || command == "block" || command == "friends")) {
      handleOwnerCommand(chatId, text);
      return;
    }
    if (command == "start" || command == "help") {
      String help = fetchText(String("/api/commands?role=") + (owner ? "owner" : "friend"));
      if (help.length() == 0) help = owner ? String(OWNER_HELP) : friendHelp();
      else if (owner) help += "\n\nFriends:\n/friends, /allow <id>, /block <id>";
      telegramSend(chatId, help);
      return;
    }
    path = "/api/command-job?name=" + urlEncode(command);
    if (!owner) path += "&role=friend&from=" + urlEncode(name);
    if (photoId.length() > 0) path += "&fileId=" + urlEncode(photoId);
    body = args;
    what = "/" + command;
  } else if (text.length() > 0) {
    path = "/api/note-job" + (owner ? String("") : "?from=" + urlEncode(name));
    body = text;
    what = "note";
  } else {
    telegramSend(chatId, "I can print text and photos. Stickers and files aren't supported yet.");
    return;
  }

  if (!owner && !takePrintSlot(chatId)) {
    telegramSend(chatId, "That's " + String(FRIEND_PRINTS_PER_HOUR) + " prints this hour, try again later.");
    return;
  }

  bool isCommand = what.startsWith("/");
  telegramSend(chatId, isCommand ? "🖨 Printing " + what + "…" : "🖨 Printing your " + what + "…");
  if (printJob(path, body, isCommand)) {
    telegramSend(chatId, "✅ Printed");
    if (!owner) telegramSend(String(TELEGRAM_CHAT_ID), name + (isCommand ? " printed " : " printed a ") + what + ".");
  } else if (lastErrorIsForSender) {
    telegramSend(chatId, "🤔 " + lastError);
  } else {
    telegramSend(chatId, "❌ Couldn't print: " + lastError +
                         (restartSoon ? "\nI'm restarting to clear it. Send it again in a minute." : ""));
  }
}

void pollTelegram() {
  if (String(TELEGRAM_BOT_TOKEN).length() < 20) return;  // bot not set up yet

  // Only keep the fields we use, to save memory.
  JsonDocument filter;
  filter["result"][0]["update_id"] = true;
  filter["result"][0]["message"]["chat"]["id"] = true;
  filter["result"][0]["message"]["from"]["first_name"] = true;
  filter["result"][0]["message"]["from"]["username"] = true;
  filter["result"][0]["message"]["text"] = true;
  filter["result"][0]["message"]["caption"] = true;
  filter["result"][0]["message"]["photo"][0]["file_id"] = true;

  JsonDocument doc;
  {
    String query = "?limit=1&timeout=" + String(TELEGRAM_WAIT_SECONDS) + "&offset=" + toText(telegramOffset) +
                   "&allowed_updates=%5B%22message%22%5D";
    String payload;
    int code = telegramCall("getUpdates", query, "", &payload, (TELEGRAM_WAIT_SECONDS + 10) * 1000);
    if (code != 200) {
      Serial.printf("Telegram answered %d (largest free block %u bytes)\n", code, ESP.getMaxAllocHeap());
      delay(5000);
      return;
    }
    if (deserializeJson(doc, payload, DeserializationOption::Filter(filter))) {
      Serial.println("Couldn't read Telegram's answer");
      return;
    }
  }  // the raw answer is freed here, before any printing

  for (JsonObject update : doc["result"].as<JsonArray>()) {
    // Move past this message before printing it, so a crash or failed print can't
    // make it print over and over. Saved so a reboot doesn't reprint it either.
    telegramOffset = update["update_id"].as<long long>() + 1;
    prefs.putLong64("tgOffset", telegramOffset);
    JsonObject m = update["message"];
    if (!m.isNull()) handleMessage(m);
  }
}

// ---------------------------------------------------------------- morning paper

void morningPaper(int today) {
  int tries = prefs.getInt("triesDay", 0) == today ? prefs.getInt("tries", 0) : 0;
  if (printJob("/api/print-job", "", false, today)) {
    prefs.putInt("lastDay", today);
    return;
  }
  if (!lastPrintStarted) {
    // Nothing reached the printer (server asleep, download cut off): no paper wasted.
    Serial.printf("Morning print failed (%s), retrying in 3 minutes\n", lastError.c_str());
    return;
  }
  tries++;
  prefs.putInt("triesDay", today);
  prefs.putInt("tries", tries);
  if (tries >= MAX_PAPER_TRIES) {
    prefs.putInt("lastDay", today);  // stop for today, to save paper
    telegramSend(String(TELEGRAM_CHAT_ID), "📰 The morning paper stopped partway " + String(tries) +
                 " times, so I gave up for today to save paper (" + lastError +
                 "). Press BOOT on the ESP32 or send /paper to try again.");
    return;
  }
  restartNow("the morning paper stopped partway; one more try from a clean start");
}

// ---------------------------------------------------------------- main

void setup() {
  Serial.begin(115200);
  delay(200);
  Serial.printf("\nMorning Print relay starting (reset reason %d)\n", (int) esp_reset_reason());
  pinMode(BUTTON_PIN, INPUT_PULLUP);
  attachInterrupt(digitalPinToInterrupt(BUTTON_PIN), onButton, FALLING);
  prefs.begin("relay", false);  // last printed day, Telegram position, friends: all survive reboots
  jobPrefs.begin("pgjobs", false);
  telegramOffset = prefs.getLong64("tgOffset", 0);
  friends = prefs.getString("friends", "");
  blocked = prefs.getString("blocked", "");

  haveFlash = LittleFS.begin(true);  // formats the storage the first time
  if (haveFlash) {
    LittleFS.remove(JOB_FILE);
    if (!LittleFS.exists(GAME_DIR)) LittleFS.mkdir(GAME_DIR);
    // Remove half-received game jobs; complete ones (.job) are kept and printed.
    File dir = LittleFS.open(GAME_DIR);
    String stale[16];
    int staleCount = 0;
    for (File f = dir.openNextFile(); f && staleCount < 16; f = dir.openNextFile()) {
      String name = f.name();
      f.close();
      if (name.endsWith(".part")) stale[staleCount++] = String(GAME_DIR) + "/" + name;
    }
    dir.close();
    for (int i = 0; i < staleCount; i++) LittleFS.remove(stale[i]);
  } else {
    Serial.println("No file storage: set Tools > Partition Scheme > Default 4MB with spiffs, and flash again");
  }

  serverBase = SERVER_URL;
  serverBase.replace("/api/print-job", "");
  while (serverBase.endsWith("/")) serverBase.remove(serverBase.length() - 1);

  tgTls.setInsecure();
  connectWifi();
  configTzTime(TZ_INFO, "pool.ntp.org", "time.google.com");
  if (prefs.getBool("cutShort", false)) {
    // Restarted after a broken print. Don't jump straight back into printing: leave time to add
    // paper, and answer Telegram meanwhile.
    gameRetryAt = millis() + 2UL * 60 * 1000;
    lastAttemptMs = millis();
  }
  startMqtt();  // reconnects by itself whenever WiFi or the broker drops
  logHealth("started");
}

void loop() {
  if (WiFi.status() != WL_CONNECTED) connectWifi();

  if (buttonPressed) {
    delay(50);
    buttonPressed = false;
    Serial.println("Button: printing the morning paper");
    if (!printJob("/api/print-job")) Serial.printf("Failed: %s\n", lastError.c_str());
  }

  struct tm now;
  bool haveTime = getLocalTime(&now, 1000);
  if (haveTime) {
    int today = (now.tm_year + 1900) * 10000 + (now.tm_mon + 1) * 100 + now.tm_mday;
    int minuteOfDay = now.tm_hour * 60 + now.tm_min;
    bool inWindow = minuteOfDay >= PRINT_HOUR * 60 + PRINT_MINUTE && now.tm_hour < GIVE_UP_HOUR;
    bool alreadyPrinted = prefs.getInt("lastDay", 0) == today;
    bool retryDue = lastAttemptMs == 0 || millis() - lastAttemptMs > RETRY_EVERY_MS;
    if (inWindow && !alreadyPrinted && retryDue && !restartSoon) {
      lastAttemptMs = millis();
      morningPaper(today);
    }
  }

  printGameJobs();
  healthCheck(haveTime ? &now : nullptr);

  // Waits up to TELEGRAM_WAIT_SECONDS for a message; returns at once when one arrives.
  if (!restartSoon) pollTelegram();
  if (restartSoon) restartNow("a print broke off; clearing the printer connection");
  delay(50);
}
