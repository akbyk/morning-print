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

### Commands

| Command | What it prints |
|---|---|
| `/paper` | today's morning paper (yours only) |
| `/todo` | a fresh to-do list (yours only) |
| `/sudoku easy\|medium\|hard` | a new sudoku with exactly one solution, answers upside down |
| `/crossword` | the day's small crossword (same all day); `/crossword new` for another |
| `/fortune` | a fortune cookie with lucky numbers |
| `/qr <link or text> small\|medium\|big` | a QR code |
| `/book <Goodreads link or title>` | cover, title, author, rating and description |
| `/movie <Letterboxd or IMDb link, or title>` | poster, director, year, runtime, rating, plot, a spot for your own rating and a QR code |
| `/album <Spotify or Apple Music link, or album and artist>` | big cover and a track list to tick off while you listen |
| `/game <Steam link or game name>` | header art, genres, Metacritic score, price, and started / finished / verdict lines |
| `/recipe <recipe link>` | photo, ingredient checklist and numbered steps, for the kitchen |
| `/wiki <topic, Wikipedia link or random>` | an encyclopedia card; start with `tr` for Turkish Wikipedia |
| `/playlist <Spotify link>` | cover, songs (if Spotify allows) and a QR code to it |
| `/onthisday` | three moments from history and one birthday (`/onthisday tr` for Turkish Wikipedia) |
| `/xkcd` | the latest xkcd comic with its hover text; `/xkcd 353` for a certain one, `/xkcd random` for a surprise (wide comics print sideways) |
| `/poem` | a short poem (14 lines or fewer), laid out like a little broadside |
| `/apod` | NASA's Astronomy Picture of the Day; add a date like `2024-04-08` for another day (videos print a frame and a QR code) |
| `/dino` | today's Dinosaur Comics, sideways so it's readable |
| `/smbc` | today's SMBC; tall strips print as a long ribbon |
| `/oldcomic krazy\|nemo` | a random Krazy Kat or Little Nemo from before 1931 (big Nemo pages print only their last panels, sideways and larger) |
| `/pepper` | the next page of Pepper&Carrot, it remembers where you are; `/pepper 3 2` jumps to episode 3, page 2 |
| `/fable` | one of Aesop's fables with its moral |
| `/story` | a short story with a moral |
| `/tomorrow` | today's science fiction flash story from 365 Tomorrows |
| `/closet` | the newest curiosity from Futility Closet |
| `/pdr` | the newest Public Domain Review essay: picture, introduction and a QR code |
| `/poemday` | the Poetry Foundation's poem of the day, laid out like `/poem` |
| `/lowtech` | the opening of a random Low-tech Magazine article |
| `/engraving` | a random engraving from a Victorian book |
| `/launch` | the next rocket launch in your time zone, with a countdown |
| `/hn` | the top five Hacker News stories, each with points and a QR code |
| `/hashtag <tag>` | the newest Mastodon post with that hashtag (posts marked sensitive are skipped) |
| `/habit <habit>` | a month of big boxes to paint in; `/habit read, water, stretch` for one row per habit; add `next` for next month |
| `/list <title:> item, item` | a checklist; one item per line works too |
| `/ticket <event> \| <when> \| <where>` | a ticket with seat, barcode and tear-off stub; send it as a photo's caption to use the photo as the logo (default logo: `src/main/resources/images/ticket-logo.png`, optional) |
| `/stamp <word>` | a small rubber stamp to cut out; add `round` for a round one |
| `/help` | everything you can print, by topic (sent as a message, not printed); friends get the list without your private commands |

A command can also be sent as the caption of a photo; the photo goes along (that's how `/ticket` gets its logo).

The ESP32 forwards every `/command` to the server, so **adding a command never needs reflashing**:
add a class implementing `PrintCommand` in `commands/`, push, and the bot knows it. Preview any
command in the browser: `/command.png?name=sudoku&args=hard&token=...`

Your own fortunes and crossword words go in `src/main/resources/text/` (one per line).

`/book` reads the structured data on Goodreads pages; if Goodreads blocks the server it uses
Open Library instead. `/playlist` works without keys (cover, title, QR code). For the song list,
create a free app at developer.spotify.com and set `SPOTIFY_CLIENT_ID` and `SPOTIFY_CLIENT_SECRET`
on Render. Spotify has been tightening what apps can read, so some playlists may still come back
without songs.

`/movie` does the same with Letterboxd and IMDb film pages (boxd.it short links work too); if a
site blocks the server, or you send a title, it uses Wikipedia instead (no key needed).
`/recipe` reads the recipe data almost every recipe site publishes for Google, so most sites work.
`/album` uses the Spotify keys if set, and otherwise Spotify's public player page; Apple Music links
and plain names use Apple's free iTunes search. `/game` and `/wiki` use Steam's and Wikipedia's free APIs.
`/xkcd`, `/poem` (PoetryDB) and `/apod` need no keys either. NASA retired the old
`api.nasa.gov/planetary/apod` API in December 2026, so `/apod` uses its replacement on science.nasa.gov.
The latest comic and today's picture are kept in memory for the day (until the server sleeps).

The feed commands (`/dino`, `/smbc`, `/engraving`, `/tomorrow`, `/closet`, `/pdr`, `/poemday`, `/hn`,
`/lowtech`, `/hashtag`) share `FeedClient`, which reads RSS and Atom and keeps each feed for an hour or a day.
To add another, extend `FeedCommand`. None of them need keys. `/fable` and `/story` read
`src/main/resources/text/fables.json` and `stories.json`, so they always work.
`/pepper` keeps its place in the Proving Grounds database when that's set up (in its own schema);
without a database it uses a small file, which a free host forgets whenever it sleeps.
Opening `/command.png?name=pepper` in a browser counts as reading the page too.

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

## 7. Proving Grounds: an RPG of your tasks

A harsh little Wizardry-style game played with your real life. Your Todoist tasks are the
blows; events in a **Dungeon** Google Calendar are the monsters; a separate Telegram bot is the
controller; and the printer prints the chronicle: omens, revelations, victories, the Inn, death.

- **Finishing a task** earns XP and gold, trains a stat (by keyword, then label, then project:
  School/Grimoire → I.Q., Career → CHA, Daily Quests → PIETY, Inbox → STRENGTH), and strikes the
  nearest monster (or the one whose title shares a word with the task, or the one you `/target`).
- **Dungeon events** spawn as an UNSEEN BEING 10 days before (21 with `!` in the title, at once
  with `!!` for Werdna). The event's label sets the type: Exam, Interview, Deadline, Gathering
  (no label: a guess from the title). The first hit reveals it. If it's still alive when the
  event starts, it strikes you for its remaining HP. Deleting the event, or postponing it a third
  time, is a flee attempt.
- **The Inn** is the only way to heal and level up: complete a weekly recurring task called
  "Rest at the Inn". Stats grow there with the XP they earned that week; neglected ones may drop.
- **Murphy's Ghost** falls every day you reach your Todoist daily goal.
- Nothing prints between 23:00 and 08:00; slips made at night print at the first wake after 08:00.

- **The backlog bites.** Every night, each overdue quest costs 1–3 HP (by priority) and each
  missed daily 2 HP, at most 40% of your max HP per night. Tasks already overdue when you roll a
  hero get 3 days' grace. Only the Inn heals.
- **Death is sticky.** At 0 HP you're DEAD: tasks still earn gold (no XP), monsters pass you by.
  `/temple` costs 100 gold × level and may fail (VIT, PIETY, LUCK and alignment set the odds);
  a failure turns you to ASHES (250 × level to try again), and failing that, you're LOST. Left
  alone, the dead turn to ashes after 14 days and ashes are lost 14 days later. The tombstone
  prints, the hero joins the Hall of the Fallen, and a Softcore hero leaves 10% of their XP to
  the next one.
- **Loot is your real wishlist.** Every slain monster leaves a chest (30% trapped: poison, gas,
  an alarm that wakes a new monster, a teleporter that eats the loot, a stunner); quests
  sometimes drop something too. Items come out unidentified (?POTION, ?SCROLL, ?RING, ?STAFF by
  rarity) and become one of your `/wishlist` rewards when Boltac identifies them, unless they're
  cursed (LUCK −2 until the Temple lifts it). Or sell them unseen, or buy outright at Boltac's.
  `/use` prints a claim slip: that's your cue to go get the real thing. An empty rarity drops gold.
- **Alignment** watches your promises: finishing dated quests on time is +1, finishing very
  late −2, pushing a date later −1, removing a date −1, deleting an overdue task −1 (a zombie
  that sat untouched for 14 days is free to delete). +10 over 30 days is Good (better odds at the
  Temple), −10 is Evil (+25% gold from kills, worse odds).

- **Zombies.** An overdue or undated quest that sits untouched for 14 days rises as a zombie
  and hurts every night (its overdue damage + 1). Finish it for +10 XP, or delete it for free.
  Put a "Someday" list in `game.rules.ignored-projects` if you keep one.
- **Spells.** You're a Mage: 17 Wizardry spells in 7 levels, learned at the Inn as you level
  (spell level n at character level 2n−1 with I.Q. 10+n), cast with `/cast`, refilled at the Inn.
  HALITO doubles your next hit, KATINO and SOPIC spare a task tonight, DUMAPIC prints the map,
  MAHALITO and friends hit monsters directly, MORLIS/MAMORLIS soften arrivals, ZILWAN resets
  zombies, MALOR forgives a reschedule, HAMAN trades a level for a boon.
- **CAMP** (`/camp`, `/leave`) is the only pause, for real illness or travel: the backlog can't
  hurt you, monsters wait at the camp's edge and strike when you leave. 10 gold × level a night,
  5 nights a month.
- **Friends** who send `/start` to your game bot can `/bless` you once a day (+2 LUCK for a day,
  up to 3 at once). That's all they can do. `/ban <name>` if needed.
- **Werdna** (`!!` in the title, for the graduation defense) spawns at once with 300 HP, is never
  the default target, and takes 1 extra damage from every I.Q. task. Slay him for the printed
  Amulet of Werdna and the title Werdna-slayer.

Every number (XP, HP, damage, prices, timings) is in `application.yml` under `game.rules`.

### Setup (all free, about 30 minutes)

Do these in order; step 8 tells you if anything's wrong.

1. **Neon** (neon.tech): sign up, create a project (region near Frankfurt is fine), then
   Connect → copy the connection string that starts with `postgresql://`.
2. **EMQX Cloud** (emqx.com → Serverless, free; keep the spend limit at 0): create a
   deployment. In Access Control → Authentication add two users: one for the app (e.g. `app`)
   and one for the ESP32 (e.g. `esp32`). Copy the address from the Overview page
   (`xxxx.ala.eu-central-1.emqxsl.com`).
3. **Telegram**: message @BotFather → `/newbot` → a second bot just for the game. Copy its token.
4. **Google Cloud** (console.cloud.google.com): create a project → enable "Google Calendar API"
   → IAM & Admin → Service accounts → create one → Keys → Add key → JSON. Keep the file.
   Then in Google Calendar: create a calendar called **Dungeon**, add the labels Exam, Interview,
   Deadline and Gathering to it, share it with the service account's email ("See all event
   details"), and copy its Calendar ID from Settings → Integrate calendar.
5. **Todoist**: create a weekly recurring task "Rest at the Inn" (e.g. every Sunday, in Daily
   Quests). The game uses the same `TODOIST_TOKEN` as the newspaper.
6. **Render** → your service → Environment, add:

   | Variable | Value |
   |---|---|
   | `GAME_ENABLED` | `true` |
   | `GAME_DATABASE_URL` | Neon's `postgresql://...` string |
   | `GAME_TELEGRAM_BOT_TOKEN` | the game bot's token |
   | `GAME_CALENDAR_ID` | the Dungeon calendar's ID |
   | `GAME_GOOGLE_SERVICE_ACCOUNT` | the whole JSON key file's contents |
   | `GAME_MQTT_URL` | `ssl://xxxx.ala.eu-central-1.emqxsl.com:8883` |
   | `GAME_MQTT_USERNAME` / `GAME_MQTT_PASSWORD` | the app's EMQX credentials |

   Save; Render redeploys. On start the app creates its tables and points the bot's webhook at
   itself (Render provides `RENDER_EXTERNAL_URL`).
7. **Your chat id**: message the game bot anything. It replies with your chat id; add it as
   `GAME_OWNER_CHAT_ID` on Render and save again.
8. **Check**: open `https://<your-app>.onrender.com/game/check?token=<BRIEF_TOKEN>` (or send
   `/check` to the bot). Every line should be ✅; each ❌ says what to fix.
9. **ESP32**: add to `secrets.h`
   `#define MQTT_URI "mqtts://xxxx.ala.eu-central-1.emqxsl.com:8883"`, `MQTT_USERNAME` and
   `MQTT_PASSWORD` (the ESP32's EMQX credentials), and reflash. Then send `/testprint` to the
   game bot (or open `/game/test-print?token=...`): a test slip should print within seconds.
10. **cron-job.org**: four jobs calling `https://<your-app>.onrender.com/wake?token=<BRIEF_TOKEN>`
    at 08:00, 13:00, 18:00 and 22:00 (timezone Europe/Istanbul). Never ping more often: Render's
    free hours would run out. The 22:00 one matters most: it's the snapshot the nightly backlog
    is judged by.
11. **Play**: `/roll <name>` in the game bot, spend your points, pick Hardcore or Softcore, Accept.
    Fill your wishlist with real rewards, e.g. `/wishlist add "fancy coffee" common`,
    `/wishlist add "new sketchbook" uncommon`, `/wishlist add "concert ticket" rare`,
    `/wishlist add "Lycian Way trip" legendary` (until then, loot drops as gold), and put your
    next exam in the Dungeon calendar.

### Game bot commands

| Command | |
|---|---|
| `/status` | HP, XP, gold, Murphy's Ghost and the monsters coming for you |
| `/sheet` | Prints your character sheet (also at `GET /game/sheet.png?token=...`) |
| `/target`, `/target <n>`, `/target off` | List monsters, focus one, or go back to the nearest |
| `/roll <name>` | Create a hero (only when you have none) |
| `/teach "word" stat` | Tasks containing the word train that stat (iq, cha, pie, vit, str) |
| `/room <name>` / `/room off` | Cap what the Inn may charge |
| `/inventory` | Your items, with identify and sell prices |
| `/boltac` | Boltac's Trading Post: prices, and your wishlist for sale |
| `/identify <n>`, `/sell <n>`, `/use <n>`, `/buy <n>` | Items: reveal, sell unseen, claim (prints a slip), buy |
| `/wishlist add "fancy coffee" common`, `/wishlist`, `/wishlist remove <n>` | The real rewards loot can turn into |
| `/temple`, `/temple uncurse` | Raise the dead, or lift curses (100 gold) |
| `/hall` | The Hall of the Fallen (also prints) |
| `/spells`, `/cast <SPELL> [target]` | Your spellbook; targets are monster numbers or words from a task's title |
| `/camp`, `/leave` | Pause the backlog for illness or travel |
| `/bestiary` | Monsters slain, escaped and survived (also prints) |
| `/friends`, `/ban <name>`, `/unban <name>` | Who can bless you |
| `/check`, `/testprint` | Setup check; a test slip right now |
| reply `2 cha` to a digest | Move that task's XP to another stat |

Each wake that changed something sends one digest message; nothing else pings you.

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
[biweekly](https://github.com/mangstadt/biweekly). Game slips use IBM Plex Mono and Press Start 2P,
also SIL Open Font License (see `src/main/resources/fonts/game`). Proving Grounds is a fan homage
to Sir-Tech's *Wizardry: Proving Grounds of the Mad Overlord* (1981).
