// Morning Print relay for ESP32 (Arduino core 3.x)
//
// Sits on your home WiFi next to the printer. Every morning at PRINT_HOUR:PRINT_MINUTE it
// downloads today's page from the Spring Boot app (/api/print-job) and forwards the bytes
// to the printer on port 9100. Press the BOOT button to print immediately.
//
// Copy secrets.example.h to secrets.h and fill it in before flashing.

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <Preferences.h>
#include <time.h>
#include "secrets.h"

// ---------------------------------------------------------------- settings
const int PRINT_HOUR = 7;
const int PRINT_MINUTE = 0;
const int GIVE_UP_HOUR = 12;                     // if nothing printed by noon, skip that day
const char* TZ_INFO = "<+03>-3";                 // Turkey: UTC+3 all year, no DST
const int BUTTON_PIN = 0;                        // BOOT button on most ESP32 dev boards
const unsigned long RETRY_EVERY_MS = 3UL * 60 * 1000;

Preferences prefs;
unsigned long lastAttemptMs = 0;

void connectWifi() {
  if (WiFi.status() == WL_CONNECTED) return;
  Serial.printf("Connecting to %s", WIFI_SSID);
  WiFi.mode(WIFI_STA);
  WiFi.begin(WIFI_SSID, WIFI_PASSWORD);
  for (int i = 0; i < 60 && WiFi.status() != WL_CONNECTED; i++) {
    delay(500);
    Serial.print('.');
  }
  if (WiFi.status() == WL_CONNECTED) {
    Serial.print(" connected, IP ");
    Serial.println(WiFi.localIP());
  } else {
    Serial.println(" failed");
  }
}

// Downloads the page and streams it to the printer. Returns true only if every byte got through.
bool fetchAndPrint() {
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) return false;

  WiFiClientSecure tls;
  tls.setInsecure();  // skips certificate checks; see README "Security notes" to pin a CA instead

  HTTPClient http;
  http.setConnectTimeout(30000);
  http.setTimeout(120000);  // a sleeping free host can take a minute to wake up
  if (!http.begin(tls, SERVER_URL)) {
    Serial.println("Bad SERVER_URL");
    return false;
  }
  http.addHeader("X-Brief-Token", BRIEF_TOKEN);

  Serial.println("Requesting today's page...");
  int code = http.GET();
  if (code != 200) {
    Serial.printf("Server answered %d\n", code);
    http.end();
    return false;
  }
  int total = http.getSize();  // Content-Length; -1 if unknown

  WiFiClient printer;
  if (!printer.connect(PRINTER_IP, PRINTER_PORT, 5000)) {
    Serial.printf("Can't reach printer at %s:%d\n", PRINTER_IP, PRINTER_PORT);
    http.end();
    return false;
  }

  WiFiClient* body = http.getStreamPtr();
  uint8_t buf[1024];
  int sent = 0;
  unsigned long lastData = millis();
  while (total < 0 || sent < total) {
    size_t avail = body->available();
    if (avail > 0) {
      size_t n = body->readBytes(buf, avail < sizeof(buf) ? avail : sizeof(buf));
      size_t written = 0;
      while (written < n) {
        size_t w = printer.write(buf + written, n - written);
        if (w == 0) {
          if (!printer.connected()) break;
          delay(5);
        }
        written += w;
      }
      if (written < n) break;  // printer went away
      sent += n;
      lastData = millis();
    } else if (!body->connected()) {
      break;  // server finished (or dropped)
    } else if (millis() - lastData > 30000) {
      break;  // stalled
    } else {
      delay(2);
    }
  }

  printer.flush();
  delay(200);
  printer.stop();
  http.end();

  bool ok = total < 0 ? sent > 0 : sent == total;
  Serial.printf("Forwarded %d/%d bytes: %s\n", sent, total, ok ? "OK" : "INCOMPLETE");
  return ok;
}

void setup() {
  Serial.begin(115200);
  delay(200);
  pinMode(BUTTON_PIN, INPUT_PULLUP);
  prefs.begin("relay", false);  // remembers the last printed day across reboots
  connectWifi();
  configTzTime(TZ_INFO, "pool.ntp.org", "time.google.com");
}

void loop() {
  if (WiFi.status() != WL_CONNECTED) connectWifi();

  // Manual print: press BOOT.
  if (digitalRead(BUTTON_PIN) == LOW) {
    delay(50);
    if (digitalRead(BUTTON_PIN) == LOW) {
      Serial.println("Button pressed: printing now");
      fetchAndPrint();
      while (digitalRead(BUTTON_PIN) == LOW) delay(10);
    }
  }

  struct tm now;
  if (getLocalTime(&now, 1000)) {
    int today = (now.tm_year + 1900) * 10000 + (now.tm_mon + 1) * 100 + now.tm_mday;
    int minuteOfDay = now.tm_hour * 60 + now.tm_min;
    bool inWindow = minuteOfDay >= PRINT_HOUR * 60 + PRINT_MINUTE && now.tm_hour < GIVE_UP_HOUR;
    bool alreadyPrinted = prefs.getInt("lastDay", 0) == today;
    bool retryDue = lastAttemptMs == 0 || millis() - lastAttemptMs > RETRY_EVERY_MS;

    if (inWindow && !alreadyPrinted && retryDue) {
      lastAttemptMs = millis();
      if (fetchAndPrint()) {
        prefs.putInt("lastDay", today);
      } else {
        Serial.println("Will retry in 3 minutes");
      }
    }
  }
  delay(1000);
}
