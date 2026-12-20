// Morning Print relay for ESP32 (Arduino core 3.x)
//
// Sits on your home WiFi next to the printer and does three things:
//   1. Every morning at PRINT_HOUR:PRINT_MINUTE it prints the morning paper.
//   2. It listens to your Telegram bot and prints what people send it:
//        text      -> a note
//        photo     -> the photo (with its caption)
//        /paper    -> the morning paper again      (owner only)
//        /todo     -> a fresh to-do list           (owner only)
//   3. BOOT button -> the morning paper, right now.
//
// Friends: anyone new who messages the bot is asked to wait, and you (the owner) get a
// message with /allow <id>. Friends can send notes and photos, which print with their name,
// up to FRIEND_PRINTS_PER_HOUR each. Owner commands: /allow <id>, /block <id>, /friends.
// The friends list is stored on the ESP32, so it survives reboots and reflashing.
//
// Needs the ArduinoJson library (Library Manager -> "ArduinoJson" by Benoit Blanchon, v7).
// Copy secrets.example.h to secrets.h and fill it in before flashing.

#include <WiFi.h>
#include <WiFiClientSecure.h>
#include <HTTPClient.h>
#include <Preferences.h>
// Telegram chat ids can be bigger than 32 bits. (No comment on the #define line itself:
// ArduinoJson pastes this value into a name, and a comment there breaks the build.)
#define ARDUINOJSON_USE_LONG_LONG 1
#include <ArduinoJson.h>
#include <time.h>
#include "secrets.h"

// ---------------------------------------------------------------- settings
const int PRINT_HOUR = 7;
const int PRINT_MINUTE = 0;
const int GIVE_UP_HOUR = 12;                     // if nothing printed by noon, skip that day
const char* TZ_INFO = "<+03>-3";                 // Turkey: UTC+3 all year, no DST
const int BUTTON_PIN = 0;                        // BOOT button on most ESP32 dev boards
const unsigned long RETRY_EVERY_MS = 3UL * 60 * 1000;
// Long polling: Telegram holds each request open this long, so BOOT can take ~10 s to react.
const int TELEGRAM_WAIT_SECONDS = 10;
const int FRIEND_PRINTS_PER_HOUR = 5;
const char* OWNER_NAME = "Alaz";                 // how the bot refers to you when talking to friends

Preferences prefs;
unsigned long lastAttemptMs = 0;
long long telegramOffset = 0;
volatile bool buttonPressed = false;
String lastError;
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

// ---------------------------------------------------------------- helpers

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

String urlEncode(const String& s) {
  const char* hex = "0123456789ABCDEF";
  String out;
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

// ---------------------------------------------------------------- printing

// Asks the server for a print job and streams it to the printer.
// GET when body is empty, POST (UTF-8 text) otherwise. On failure, lastError says why.
bool printJob(const String& path, const String& body = "") {
  lastError = "";
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) {
    lastError = "the relay has no WiFi";
    return false;
  }

  WiFiClientSecure tls;
  tls.setInsecure();  // skips certificate checks; see README "Security notes"

  HTTPClient http;
  http.setConnectTimeout(30000);
  http.setTimeout(120000);  // a sleeping free host can take a minute to wake up
  if (!http.begin(tls, serverBase + path)) {
    lastError = "SERVER_URL in secrets.h looks wrong";
    return false;
  }
  http.addHeader("X-Brief-Token", BRIEF_TOKEN);
  const char* wanted[] = {"Content-Type"};
  http.collectHeaders(wanted, 1);

  Serial.printf("Requesting %s ...\n", path.c_str());
  int code;
  if (body.length() > 0) {
    http.addHeader("Content-Type", "text/plain; charset=utf-8");
    code = http.POST(body);
  } else {
    code = http.GET();
  }
  if (code != 200) {
    lastError = code < 0 ? "couldn't reach the server (" + http.errorToString(code) + ")"
                         : "the server answered " + String(code);
    http.end();
    return false;
  }
  // A sleeping free host can answer with an HTML "starting up" page. Never print that.
  String type = http.header("Content-Type");
  if (!type.startsWith("application/octet-stream")) {
    lastError = "the server is still waking up, try again in a minute";
    http.end();
    return false;
  }
  int total = http.getSize();

  WiFiClient printer;
  if (!printer.connect(PRINTER_IP, PRINTER_PORT, 5000)) {
    lastError = String("can't reach the printer at ") + PRINTER_IP + ", is it on?";
    http.end();
    return false;
  }

  WiFiClient* stream = http.getStreamPtr();
  uint8_t buf[1024];
  int sent = 0;
  unsigned long lastData = millis();
  while (total < 0 || sent < total) {
    size_t avail = stream->available();
    if (avail > 0) {
      size_t n = stream->readBytes(buf, avail < sizeof(buf) ? avail : sizeof(buf));
      size_t written = 0;
      while (written < n) {
        size_t w = printer.write(buf + written, n - written);
        if (w == 0) {
          if (!printer.connected()) break;
          delay(5);
        }
        written += w;
      }
      if (written < n) break;
      sent += n;
      lastData = millis();
    } else if (!stream->connected()) {
      break;
    } else if (millis() - lastData > 30000) {
      break;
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
  if (!ok) lastError = "the transfer was cut off halfway";
  return ok;
}

// ---------------------------------------------------------------- Telegram

String telegramUrl(const char* method) {
  return String("https://api.telegram.org/bot") + TELEGRAM_BOT_TOKEN + "/" + method;
}

void telegramSend(const String& chatId, const String& text) {
  WiFiClientSecure tls;
  tls.setInsecure();
  HTTPClient http;
  if (!http.begin(tls, telegramUrl("sendMessage"))) return;
  http.addHeader("Content-Type", "application/json");
  JsonDocument doc;
  doc["chat_id"] = chatId;
  doc["text"] = text;
  String out;
  serializeJson(doc, out);
  http.POST(out);
  http.end();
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
  return String("Send me a note or a photo and it prints on ") + OWNER_NAME + "'s printer, with your name on it.";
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
    telegramSend(id, String("You're in! Send me a note or a photo and it prints on ") + OWNER_NAME + "'s printer.");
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
  if (!photos.isNull() && photos.size() > 0) {
    // Telegram sends several sizes; the last one is the largest.
    String fileId = photos[photos.size() - 1]["file_id"] | "";
    path = "/api/photo-job?fileId=" + urlEncode(fileId);
    if (caption.length() > 0) path += "&caption=" + urlEncode(caption);
    path += from;
    what = "photo";
  } else if (text.startsWith("/")) {
    if (owner && text.startsWith("/paper")) {
      path = "/api/print-job";
      what = "morning paper";
    } else if (owner && text.startsWith("/todo")) {
      path = "/api/todo-job";
      what = "to-do list";
    } else if (owner && (text.startsWith("/allow") || text.startsWith("/block") || text.startsWith("/friends"))) {
      handleOwnerCommand(chatId, text);
      return;
    } else if (!owner && (text.startsWith("/paper") || text.startsWith("/todo"))) {
      telegramSend(chatId, String("That one's only for ") + OWNER_NAME + ". " + friendHelp());
      return;
    } else {
      telegramSend(chatId, owner ? String(OWNER_HELP) : friendHelp());  // /start, /help and anything unknown
      return;
    }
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

  telegramSend(chatId, "🖨 Printing your " + what + "…");
  if (printJob(path, body)) {
    telegramSend(chatId, "✅ Printed");
    if (!owner) telegramSend(String(TELEGRAM_CHAT_ID), name + " printed a " + what + ".");
  } else {
    telegramSend(chatId, "❌ Couldn't print: " + lastError);
  }
}

void pollTelegram() {
  if (String(TELEGRAM_BOT_TOKEN).length() < 20) return;  // bot not set up yet
  connectWifi();
  if (WiFi.status() != WL_CONNECTED) return;

  WiFiClientSecure tls;
  tls.setInsecure();
  HTTPClient http;
  http.setTimeout((TELEGRAM_WAIT_SECONDS + 10) * 1000);
  String url = telegramUrl("getUpdates") + "?limit=1&timeout=" + String(TELEGRAM_WAIT_SECONDS) +
               "&offset=" + toText(telegramOffset) + "&allowed_updates=%5B%22message%22%5D";
  if (!http.begin(tls, url)) return;
  int code = http.GET();
  if (code != 200) {
    Serial.printf("Telegram answered %d\n", code);
    http.end();
    delay(5000);
    return;
  }
  String payload = http.getString();
  http.end();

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
  if (deserializeJson(doc, payload, DeserializationOption::Filter(filter))) {
    Serial.println("Couldn't read Telegram's answer");
    return;
  }
  for (JsonObject update : doc["result"].as<JsonArray>()) {
    // Move past this message before printing it, so a crash or failed print can't
    // make it print over and over. Saved so a reboot doesn't reprint it either.
    telegramOffset = update["update_id"].as<long long>() + 1;
    prefs.putLong64("tgOffset", telegramOffset);
    JsonObject m = update["message"];
    if (!m.isNull()) handleMessage(m);
  }
}

// ---------------------------------------------------------------- main

void setup() {
  Serial.begin(115200);
  delay(200);
  pinMode(BUTTON_PIN, INPUT_PULLUP);
  attachInterrupt(digitalPinToInterrupt(BUTTON_PIN), onButton, FALLING);
  prefs.begin("relay", false);  // last printed day, Telegram position, friends: all survive reboots
  telegramOffset = prefs.getLong64("tgOffset", 0);
  friends = prefs.getString("friends", "");
  blocked = prefs.getString("blocked", "");

  serverBase = SERVER_URL;
  serverBase.replace("/api/print-job", "");
  while (serverBase.endsWith("/")) serverBase.remove(serverBase.length() - 1);

  connectWifi();
  configTzTime(TZ_INFO, "pool.ntp.org", "time.google.com");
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
  if (getLocalTime(&now, 1000)) {
    int today = (now.tm_year + 1900) * 10000 + (now.tm_mon + 1) * 100 + now.tm_mday;
    int minuteOfDay = now.tm_hour * 60 + now.tm_min;
    bool inWindow = minuteOfDay >= PRINT_HOUR * 60 + PRINT_MINUTE && now.tm_hour < GIVE_UP_HOUR;
    bool alreadyPrinted = prefs.getInt("lastDay", 0) == today;
    bool retryDue = lastAttemptMs == 0 || millis() - lastAttemptMs > RETRY_EVERY_MS;

    if (inWindow && !alreadyPrinted && retryDue) {
      lastAttemptMs = millis();
      if (printJob("/api/print-job")) {
        prefs.putInt("lastDay", today);
      } else {
        Serial.printf("Morning print failed (%s), retrying in 3 minutes\n", lastError.c_str());
      }
    }
  }

  // Waits up to TELEGRAM_WAIT_SECONDS for a message; returns at once when one arrives.
  pollTelegram();
  delay(200);
}
