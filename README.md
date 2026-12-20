# morning-print

Prints a little daily newspaper on an HPRT TP80NB (or any 80 mm ESC/POS network printer) every
morning: weather for a set location, today's Google Calendar events, and Todoist tasks due today
or overdue.

```
 Spring Boot app (cloud)                       your home network
 ┌──────────────────────────┐   HTTPS     ┌───────────┐  TCP 9100  ┌──────────┐
 │ Open-Meteo  ─┐           │ ◄────────── │  ESP32    │ ─────────► │ TP80NB   │
 │ Google ICS  ─┼─► render ─┼─ /api/print-job  relay  │            │ printer  │
 │ Todoist API ─┘  576px PNG│             └───────────┘            └──────────┘
 └──────────────────────────┘    07:00 every day, or press BOOT
```

![sample printout](docs/sample-brief.png)

The page is drawn as an image (Java2D, bundled fonts) and sent as ESC/POS raster graphics, so
Turkish characters always print correctly and the layout is the same everywhere.

## Modes

| `PRINTER_MODE` | Where the app runs | Who decides when to print |
|---|---|---|
| `relay` (default) | Anywhere, including a free cloud host | The ESP32 (07:00) |
| `direct` | On your home network (laptop, homelab, Pi) | The app (`brief.printer.cron`) |
| `none` | Anywhere | Nobody: previews only |

A cloud server can't reach a printer at `192.168.x.x`, and free hosts usually sleep, which is why
the ESP32 pulls the page instead of the server pushing it.

## 1. Get your keys

- **Google Calendar:** calendar.google.com → Settings → click your calendar under "Settings for
  my calendars" → *Integrate calendar* → copy **Secret address in iCal format**. Anyone with
  this link can read that calendar, so treat it like a password (you can reset it on the same page).
  For more calendars, add more `feeds` entries in `application.yml`.
- **Todoist:** Settings → Integrations → Developer → copy the **API token**.
- **Access token for this app:** any long random string, e.g. `openssl rand -hex 24`.

## 2. Try it locally (no printer needed)

```bash
# Layout only, no keys: renders target/sample-brief.png
mvn test

# With your real data: open http://localhost:8080/preview.png
GOOGLE_CALENDAR_ICS_URL='https://calendar.google.com/calendar/ical/...basic.ics' \
TODOIST_TOKEN='...' \
PRINTER_MODE=none \
mvn spring-boot:run
```

`/preview.png?date=2026-12-24` previews another day.

## 3. Printer on the network

1. Plug the printer into your router with Ethernet.
2. Find its IP: most HPRT printers print a self-test page with network settings if you hold
   **FEED** while switching them on. Your router's device list works too.
3. Reserve that IP in your router (DHCP reservation) so it never changes.
4. Test from a laptop on the same network:

```bash
PRINTER_MODE=direct PRINTER_HOST=192.168.1.50 \
GOOGLE_CALENDAR_ICS_URL='...' TODOIST_TOKEN='...' mvn spring-boot:run

curl -X POST http://localhost:8080/api/print-now
```

If the paper comes out blank or garbled, check the printer's print width is 72 mm (576 dots),
which is the factory default for 80 mm paper.

## 4. Deploy to a cloud host

Use the included `Dockerfile` on any host that runs Docker images. Set these environment variables:

| Variable | Value |
|---|---|
| `GOOGLE_CALENDAR_ICS_URL` | secret iCal address |
| `TODOIST_TOKEN` | Todoist API token |
| `BRIEF_TOKEN` | your random access token (**required** on a public URL) |
| `PRINTER_MODE` | `relay` |
| `TZ` | `Europe/Istanbul` |

Optional: `WEATHER_PLACE`, `WEATHER_REGION` to change the forecast location, `PORT` if your
host needs it. The health check path is `/health` (no token needed).

To view the preview on a deployed app: `https://your-app/preview.png?token=YOUR_TOKEN`.

## 5. ESP32 relay

1. Arduino IDE with the **esp32 by Espressif** boards package (3.x).
2. Copy `relay/esp32-relay/secrets.example.h` to `secrets.h` and fill in WiFi, server URL,
   `BRIEF_TOKEN` and the printer IP.
3. Flash `relay/esp32-relay/esp32-relay.ino`. Open the Serial Monitor at 115200 to watch it.
4. Press **BOOT** to print right away. Otherwise it prints at 07:00, retries every 3 minutes if
   something fails, gives up at noon, and remembers across reboots that today is done.

The print time lives in the sketch (`PRINT_HOUR`, `PRINT_MINUTE`) in relay mode, and in
`brief.printer.cron` in direct mode.

## 6. Telegram bot: print from your phone

Message your bot and the ESP32 prints it: text becomes a note, a photo prints dithered with its
caption, `/paper` prints the morning paper and `/todo` prints a fresh to-do list. The ESP32 checks
Telegram every few seconds, so your server can still sleep when nobody is printing. Only your own
chat can print; anyone else gets a polite no.

1. In Telegram, message **@BotFather**, send `/newbot`, pick a name and a username ending in `bot`.
   Copy the token it gives you.
2. On Render, add the environment variable `TELEGRAM_BOT_TOKEN` with that token (the server needs
   it to download photos).
3. In Arduino IDE, install the **ArduinoJson** library (Library Manager, by Benoit Blanchon, v7).
4. In `secrets.h`, set `TELEGRAM_BOT_TOKEN`, leave `TELEGRAM_CHAT_ID` as `"0"`, and flash.
5. Message your bot anything. It replies with your chat id. Put it in `TELEGRAM_CHAT_ID` and
   flash again.
6. Send "hello". You get "Printing…", then "Printed", and paper.

If the server was asleep, the first print can take about a minute. Previews without printing:
`/note.png?text=hello&token=...` and `/todo.png?token=...`.

### Friends

Anyone else who messages the bot is asked to wait, and you get a message like
"Deniz (@deniz) wants to print. Reply /allow 123456789 to let them." After that they can send
notes and photos, which print as "NOTE FROM DENİZ", up to 5 per hour each (`FRIEND_PRINTS_PER_HOUR`
in the sketch). `/paper` and `/todo` stay yours. You get a message whenever a friend prints.

| Command (owner only) | What it does |
|---|---|
| `/allow <id>` | let someone print |
| `/block <id>` | take it away (they can't ask again) |
| `/friends` | list who can print |

The list lives on the ESP32 (flash memory), so it survives reboots and reflashing.

## Changing things

- **Location:** `brief.weather.place` / `region` in `application.yml`, or the `WEATHER_PLACE` /
  `WEATHER_REGION` env vars. If the lookup picks the wrong place, set `latitude` and `longitude`.
- **Which tasks:** `brief.todoist.filter`, any Todoist filter query, e.g.
  `(today | overdue) & #School`. Write keywords in your Todoist app's language.
- **Title and layout:** `brief.title`, and `BriefRenderer` for everything else. Iterate with
  `mvn test -Dtest=BriefRendererTest` and look at `target/sample-brief.png`.

## Security notes

- Every endpoint except `/health` requires `BRIEF_TOKEN` (header `X-Brief-Token` or `?token=`).
- The ESP32 sketch uses `setInsecure()`, which encrypts but doesn't verify the server's
  certificate. For a hobby setup on your own WiFi that's a reasonable trade-off; to tighten it,
  replace it with `tls.setCACert(...)` using your host's root CA certificate.

## Credits

Weather by [Open-Meteo](https://open-meteo.com) (free, no key), with [MET Norway](https://api.met.no) as backup (CC BY 4.0) and [OpenStreetMap Nominatim](https://nominatim.org) as backup place lookup. Fonts: Fira Sans and Crimson
Text, SIL Open Font License (see `src/main/resources/fonts`). iCalendar parsing by
[biweekly](https://github.com/mangstadt/biweekly).
