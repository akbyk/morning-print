package io.github.akbyk.morningprint.game.telegram;

import io.github.akbyk.morningprint.game.GameService;
import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.engine.Bestiary;
import io.github.akbyk.morningprint.game.engine.GameConfig;
import io.github.akbyk.morningprint.game.engine.GameEngine;
import io.github.akbyk.morningprint.game.engine.Model;
import io.github.akbyk.morningprint.game.engine.Model.Mode;
import io.github.akbyk.morningprint.game.engine.Model.Monster;
import io.github.akbyk.morningprint.game.engine.Model.Status;
import io.github.akbyk.morningprint.game.engine.Stat;
import io.github.akbyk.morningprint.game.telegram.TelegramApi.Button;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The game's Telegram bot. Only the owner plays; everyone else is told so politely. Every owner
 * command first catches up (so /status is never stale), then answers at once.
 */
@Component
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameBot {

    private static final Logger log = LoggerFactory.getLogger(GameBot.class);
    private static final Pattern TEACH = Pattern.compile("^\"([^\"]+)\"\\s+(\\S+)$|^(\\S+)\\s+(\\S+)$");
    private static final Pattern REASSIGN = Pattern.compile("^(\\d+)?\\s*([a-zA-Z.]+)$");

    public static final List<String[]> COMMANDS = List.of(
            new String[]{"status", "HP, XP, gold and the monsters coming for you"},
            new String[]{"sheet", "Print your character sheet"},
            new String[]{"target", "List monsters, or /target <n> to focus one"},
            new String[]{"spells", "Your spellbook and points"},
            new String[]{"cast", "Cast a spell: /cast HALITO"},
            new String[]{"camp", "Pause the backlog (illness, travel). Costs gold"},
            new String[]{"leave", "Break camp"},
            new String[]{"bestiary", "Monsters slain, escaped and survived"},
            new String[]{"friends", "Who can bless you; /ban <name>"},
            new String[]{"inventory", "Your items"},
            new String[]{"boltac", "Boltac's Trading Post: prices and your wishlist"},
            new String[]{"wishlist", "Real rewards: /wishlist add \"coffee\" common"},
            new String[]{"identify", "Identify an item: /identify <n>"},
            new String[]{"use", "Claim an identified item: /use <n>"},
            new String[]{"sell", "Sell an item sight unseen: /sell <n>"},
            new String[]{"buy", "Buy a wishlist item: /buy <n>"},
            new String[]{"temple", "Resurrection, or /temple uncurse"},
            new String[]{"hall", "The Hall of the Fallen"},
            new String[]{"roll", "Create a hero: /roll <name>"},
            new String[]{"teach", "Teach a keyword: /teach \"gym\" vit"},
            new String[]{"room", "Cap what the Inn may charge: /room economy"},
            new String[]{"check", "Check the setup: database, Todoist, calendar, printer"},
            new String[]{"testprint", "Print a test slip right now"},
            new String[]{"help", "How Proving Grounds works"});

    private final GameService game;
    private final TelegramApi tg;
    private final SecureRandom random = new SecureRandom();

    private final io.github.akbyk.morningprint.game.SetupCheck setup;

    public GameBot(GameService game, TelegramApi tg, io.github.akbyk.morningprint.game.SetupCheck setup) {
        this.game = game;
        this.tg = tg;
        this.setup = setup;
    }

    /** One webhook update. Never throws: Telegram would just retry it. */
    public void handle(Json.Node update) {
        Long chat = update.get("message").get("chat").get("id").asLong();
        if (chat == null) chat = update.get("callback_query").get("message").get("chat").get("id").asLong();
        try {
            Long updateId = update.get("update_id").asLong();
            boolean fresh = true;
            try {
                if (updateId != null) fresh = Boolean.TRUE.equals(game.tx().execute(st -> game.store().firstTimeSeen(updateId)));
            } catch (Exception dbDown) {
                log.warn("Couldn't record Telegram update {}: {}", updateId, dbDown.getMessage());
            }
            if (!fresh) return;
            if (!update.get("callback_query").isNull()) {
                onButton(update.get("callback_query"));
            } else if (!update.get("message").isNull()) {
                onMessage(update.get("message"));
            }
        } catch (Exception e) {
            log.warn("Couldn't handle a Telegram update: {}", e.toString(), e);
            if (chat != null && chat.equals(game.ownerChatId())) {
                tg.send(chat, "⚠ Something went wrong: " + e.getMessage() + "\nSend /check to see which part of the setup needs fixing.");
            }
        }
    }

    // ------------------------------------------------------------------ messages

    private void onMessage(Json.Node m) {
        Long chat = m.get("chat").get("id").asLong();
        String text = m.get("text").text("").strip();
        if (chat == null) return;
        Long owner = game.ownerChatId();
        if (owner == null) {
            tg.send(chat, "Hello! This is your Proving Grounds bot. Your chat id is " + chat
                    + ".\nSet GAME_OWNER_CHAT_ID=" + chat + " on Render (Environment), and you're the adventurer.");
            return;
        }
        if (!owner.equals(chat)) {
            friendMessage(chat, m, text);
            return;
        }
        if (!m.get("reply_to_message").isNull() && !text.startsWith("/")) {
            reassign(chat, m.get("reply_to_message").get("message_id").asLong(), text);
            return;
        }
        if (!text.startsWith("/")) {
            tg.send(chat, "Send /status to see where you stand, or /help.");
            return;
        }
        String[] parts = text.split("\\s+", 2);
        String cmd = parts[0].toLowerCase(Locale.ROOT).replaceAll("@.*$", "");
        String args = parts.length > 1 ? parts[1].strip() : "";
        if (!List.of("/help", "/start", "/check", "/testprint").contains(cmd)) game.freshen();
        switch (cmd) {
            case "/start", "/help" -> tg.send(chat, help());
            case "/status" -> tg.send(chat, game.status());
            case "/sheet" -> sheet(chat);
            case "/target" -> tg.send(chat, target(args));
            case "/roll" -> roll(chat, args);
            case "/teach" -> tg.send(chat, teach(args));
            case "/room" -> tg.send(chat, room(args));
            case "/temple" -> tg.send(chat, args.equalsIgnoreCase("uncurse")
                    ? game.change((s, o) -> game.engine().uncurse(s, Instant.now(), o))
                    : game.change((s, o) -> game.engine().temple(s, Instant.now(), o)));
            case "/wishlist" -> tg.send(chat, wishlist(args));
            case "/inventory", "/inv" -> tg.send(chat, inventory());
            case "/boltac" -> tg.send(chat, boltac());
            case "/identify" -> tg.send(chat, withItem(args, "identify"));
            case "/sell" -> tg.send(chat, withItem(args, "sell"));
            case "/use" -> tg.send(chat, withItem(args, "use"));
            case "/buy" -> tg.send(chat, buy(args));
            case "/hall" -> tg.send(chat, hall());
            case "/spells" -> tg.send(chat, game.read(s -> game.engine().spellbook(s, Instant.now())));
            case "/cast" -> {
                String[] p = args.split("\\s+", 2);
                if (args.isBlank()) tg.send(chat, "Cast what? /spells lists yours, e.g. /cast HALITO");
                else tg.send(chat, game.change((s, o) -> game.engine().cast(s, p[0], p.length > 1 ? p[1] : "", Instant.now(), o)));
            }
            case "/camp" -> tg.send(chat, game.change((s, o) -> game.engine().camp(s, Instant.now(), o)));
            case "/leave" -> tg.send(chat, game.change((s, o) -> game.engine().leave(s, Instant.now(), o)));
            case "/bestiary" -> tg.send(chat, game.bestiary());
            case "/check" -> tg.send(chat, setup.report());
            case "/testprint" -> tg.send(chat, setup.testPrint());
            case "/friends" -> tg.send(chat, friends());
            case "/ban", "/unban" -> {
                boolean ban = cmd.equals("/ban");
                Integer n = args.isBlank() ? 0 : game.tx().execute(st -> game.store().setBanned(args, ban));
                tg.send(chat, args.isBlank() ? "Who? /" + (ban ? "ban" : "unban") + " <name>"
                        : n == null || n == 0 ? "No friend called " + args + ". /friends lists them."
                        : (ban ? "🚫 " + args + " can no longer bless you." : "✅ " + args + " can bless you again."));
            }
            default -> tg.send(chat, "Unknown command. Try /help.");
        }
    }

    private void sheet(long chat) {
        switch (game.printSheet()) {
            case NO_HERO -> tg.send(chat, "No hero yet. Send /roll <name> first.");
            case PRINTING -> tg.send(chat, "📜 Printing your sheet.");
            case QUEUED -> tg.send(chat, "📜 Couldn't reach the printer's broker, so your sheet is queued. It prints at the next wake (after 08:00 if it's night). /check shows what's wrong.");
        }
    }

    private String target(String args) {
        if (args.isBlank()) {
            return game.read(s -> {
                List<Monster> living = s.monsters.values().stream().filter(Monster::alive)
                        .sorted(java.util.Comparator.comparing((Monster x) -> x.arriveAt)).toList();
                if (living.isEmpty()) return "No living monsters. The dungeon is quiet.";
                StringBuilder sb = new StringBuilder("Monsters (nearest first):\n");
                for (Monster m : living) {
                    sb.append(' ').append(m.id).append(". ").append(Bestiary.shownName(m)).append(" — ")
                            .append(GameService.until(Instant.now(), m.arriveAt))
                            .append(m.pinned ? " «target»" : "").append('\n');
                }
                return sb.append("\n/target <n> focuses one; /target off goes back to the nearest.").toString();
            });
        }
        if (args.equalsIgnoreCase("off") || args.equalsIgnoreCase("none")) {
            return game.change((s, o) -> {
                game.engine().pin(s, null);
                return "Target cleared. Tasks hit the nearest monster again.";
            });
        }
        long id;
        try {
            id = Long.parseLong(args.replace("#", ""));
        } catch (NumberFormatException e) {
            return "Use /target <number> from the list, or /target off.";
        }
        return game.change((s, o) -> {
            Monster m = game.engine().pin(s, id);
            return m == null ? "No living monster #" + id + ". Send /target to see the list."
                    : "🎯 Every task now strikes " + Bestiary.shownName(m) + " until it falls or arrives.";
        });
    }

    private String teach(String args) {
        Matcher m = TEACH.matcher(args);
        if (!m.matches()) return "Use /teach \"word\" stat, e.g. /teach \"piano\" iq";
        String word = (m.group(1) != null ? m.group(1) : m.group(3)).toLowerCase(Locale.forLanguageTag("tr")).strip();
        Stat stat;
        try {
            stat = Stat.parse(m.group(2) != null ? m.group(2) : m.group(4));
        } catch (IllegalArgumentException e) {
            return "Stats: iq, cha, pie, vit, str.";
        }
        if (!stat.trainable()) return stat.label + " grows on its own; teach iq, cha, pie, vit or str.";
        game.tx().executeWithoutResult(st -> game.store().teach(word, stat));
        return "📖 Learned: tasks with \"" + word + "\" train " + stat.label + ".";
    }

    private String room(String args) {
        GameConfig c = game.engine().config();
        if (args.isBlank()) {
            return "Rooms: " + String.join(", ", c.rooms.keySet()) + ". /room <name> caps what the Inn may charge; /room off removes the cap.";
        }
        String wanted = args.equalsIgnoreCase("off") ? null : c.rooms.keySet().stream()
                .filter(r -> r.equalsIgnoreCase(args) || r.toLowerCase(Locale.ROOT).startsWith(args.toLowerCase(Locale.ROOT)))
                .findFirst().orElse("?");
        if ("?".equals(wanted)) return "No such room. Rooms: " + String.join(", ", c.rooms.keySet()) + ".";
        return game.change((s, o) -> {
            s.roomCap = wanted;
            return wanted == null ? "The Inn may give you any room you can afford."
                    : "The Inn will charge at most the " + wanted + " (" + c.rooms.get(wanted).get(0) + " g).";
        });
    }

    private void reassign(long chat, Long repliedTo, String text) {
        if (repliedTo == null) return;
        Map<Integer, String> lines = game.tx().execute(st -> game.store().digestLines(repliedTo));
        if (lines == null || lines.isEmpty()) {
            tg.send(chat, "That message has no tasks to move. Reply to a digest with \"2 cha\".");
            return;
        }
        Matcher m = REASSIGN.matcher(text.strip());
        if (!m.matches()) {
            tg.send(chat, "Reply with a line number and a stat, e.g. \"2 cha\".");
            return;
        }
        Integer line = m.group(1) == null ? (lines.size() == 1 ? lines.keySet().iterator().next() : null) : Integer.valueOf(m.group(1));
        if (line == null || !lines.containsKey(line)) {
            tg.send(chat, "Which one? Reply with its number, e.g. \"2 cha\".");
            return;
        }
        Stat stat;
        try {
            stat = Stat.parse(m.group(2));
        } catch (IllegalArgumentException e) {
            tg.send(chat, "Stats: iq, cha, pie, vit, str.");
            return;
        }
        String key = lines.get(line);
        String reply = game.change((s, o) -> {
            String problem = game.engine().reassign(s, key, stat);
            if (problem != null) return problem;
            game.store().updateCompletionStat(key, stat);
            return "✍ Line " + line + " now trains " + stat.label + ".";
        });
        tg.send(chat, reply);
    }

    // ------------------------------------------------------------------ friends

    private void friendMessage(long chat, Json.Node m, String text) {
        String name = m.get("from").get("first_name").text("A friend").strip();
        if (name.length() > 24) name = name.substring(0, 24);
        var known = game.tx().execute(st -> game.store().friend(chat));
        if (known != null && known.isPresent() && known.get().banned()) {
            tg.send(chat, "The gates of the Proving Grounds are closed to you.");
            return;
        }
        String cmd = text.split("\\s+")[0].toLowerCase(Locale.ROOT).replaceAll("@.*$", "");
        if (known == null || known.isEmpty() || cmd.equals("/start")) {
            String friendName = name;
            boolean isNew = known == null || known.isEmpty();
            game.tx().executeWithoutResult(st -> game.store().addFriend(chat, friendName));
            tg.send(chat, "⚔ Welcome to the Proving Grounds, " + name + ".\nA friend of yours is fighting their tasks here as a "
                    + "Mage. Once a day you can send /bless: it gives them +" + game.engine().config().blessingLuck
                    + " LUCK for a day. That's all you can do, and it's a lot.");
            if (isNew && game.ownerChatId() != null) {
                tg.send(game.ownerChatId(), "👋 " + name + " joined as a friend and can now /bless you. /ban " + name + " if that's wrong.");
            }
            if (!cmd.equals("/bless")) return;
        }
        if (!cmd.equals("/bless")) {
            tg.send(chat, "Send /bless once a day to give your friend +" + game.engine().config().blessingLuck + " LUCK.");
            return;
        }
        var friend = game.tx().execute(st -> game.store().friend(chat));
        if (friend != null && friend.isPresent() && friend.get().lastBlessedAt() != null
                && friend.get().lastBlessedAt().atZone(game.zone()).toLocalDate().equals(java.time.LocalDate.now(game.zone()))) {
            tg.send(chat, "You've already blessed them today. Come back tomorrow.");
            return;
        }
        String friendName = name;
        String result = game.change((s, o) -> game.engine().bless(s, friendName, Instant.now(), o));
        if (result == null) {
            tg.send(chat, "There's no hero to bless right now. Maybe tomorrow.");
        } else if (result.isEmpty()) {
            tg.send(chat, "They're already as blessed as a mortal can be. Try again tomorrow.");
        } else {
            game.tx().executeWithoutResult(st -> game.store().markBlessed(chat, Instant.now()));
            tg.send(chat, "✨ Your blessing reaches the Proving Grounds.");
            if (game.ownerChatId() != null) tg.send(game.ownerChatId(), result);
        }
    }

    private String friends() {
        var list = game.tx().execute(st -> game.store().friends());
        if (list == null || list.isEmpty()) {
            return "No friends yet. Share your game bot's link: anyone who sends it /start can /bless you once a day.";
        }
        StringBuilder sb = new StringBuilder("🙏 Friends who can bless you:\n");
        for (var f : list) {
            sb.append(" · ").append(f.name()).append(f.banned() ? " (banned)" : "")
                    .append(f.lastBlessedAt() == null ? "" : ", last blessing " + f.lastBlessedAt().atZone(game.zone()).toLocalDate())
                    .append('\n');
        }
        return sb.append("\n/ban <name> · /unban <name>").toString();
    }

    // ------------------------------------------------------------------ the economy

    private static final Pattern WISH_ADD = Pattern.compile("^add\\s+\"([^\"]+)\"\\s+(\\w+)$|^add\\s+(.+?)\\s+(\\w+)$",
            Pattern.CASE_INSENSITIVE);

    private static Model.Rarity rarity(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "common", "c" -> Model.Rarity.COMMON;
            case "uncommon", "u" -> Model.Rarity.UNCOMMON;
            case "rare", "r" -> Model.Rarity.RARE;
            case "legendary", "legend", "l" -> Model.Rarity.LEGENDARY;
            default -> null;
        };
    }

    private static String pretty(Model.Rarity r) {
        return r.name().charAt(0) + r.name().substring(1).toLowerCase(Locale.ROOT);
    }

    private String wishlist(String args) {
        String a = args.strip();
        if (a.isEmpty() || a.equalsIgnoreCase("list")) {
            List<Model.WishItem> list = game.tx().execute(st -> game.store().wishlist());
            if (list == null || list.isEmpty()) {
                return "Your wishlist is empty, so loot drops as gold.\nAdd real rewards: /wishlist add \"fancy coffee\" common"
                        + "\nRarities: common, uncommon, rare, legendary.";
            }
            StringBuilder sb = new StringBuilder("🎁 Wishlist (what loot can turn out to be):\n");
            for (Model.Rarity r : Model.Rarity.values()) {
                for (Model.WishItem w : list) {
                    if (w.rarity() == r) sb.append(' ').append(w.id()).append(". ").append(w.name()).append(" (").append(pretty(r)).append(")\n");
                }
            }
            return sb.append("\n/wishlist remove <n> takes one off.").toString();
        }
        if (a.toLowerCase(Locale.ROOT).startsWith("remove")) {
            String n = a.substring(6).strip().replace("#", "");
            try {
                long id = Long.parseLong(n);
                boolean ok = Boolean.TRUE.equals(game.tx().execute(st -> game.store().removeWish(id)));
                return ok ? "Removed #" + id + " from the wishlist. Items already found stay yours." : "No wishlist item #" + id + ".";
            } catch (NumberFormatException e) {
                return "Use /wishlist remove <number>.";
            }
        }
        Matcher m = WISH_ADD.matcher(a);
        if (!m.matches()) return "Use /wishlist add \"fancy coffee\" common (common, uncommon, rare or legendary).";
        String name = (m.group(1) != null ? m.group(1) : m.group(3)).strip();
        Model.Rarity r = rarity(m.group(2) != null ? m.group(2) : m.group(4));
        if (r == null) return "Rarity must be common, uncommon, rare or legendary.";
        if (name.length() > 60) name = name.substring(0, 60);
        String finalName = name;
        Long id = game.tx().execute(st -> game.store().addWish(finalName, r));
        return "🎁 Added #" + id + ": " + name + " (" + pretty(r) + "). It can now drop from chests.";
    }

    private String inventory() {
        return game.read(s -> {
            if (s.character == null) return "No hero yet.";
            List<Model.Item> held = s.inventory.stream().filter(Model.Item::held).toList();
            if (held.isEmpty()) return "🎒 Your pack is empty. Monsters drop chests; quests sometimes drop items.";
            StringBuilder sb = new StringBuilder("🎒 Your pack (" + s.character.gold + " gold):\n");
            for (Model.Item it : held) {
                sb.append(' ').append(it.id).append(". ").append(it.shownName());
                if (it.state == Model.ItemState.UNIDENTIFIED) {
                    sb.append(" — identify ").append(game.engine().identifyPrice(s.character, it.rarity))
                            .append("g, or sell for ").append(game.engine().config().identifyPrice.get(it.rarity.ordinal()) / 2).append('g');
                } else {
                    sb.append(" — ready: /use ").append(it.id);
                }
                sb.append('\n');
            }
            return sb.append("\n/identify <n> · /sell <n> · /use <n>").toString();
        });
    }

    private String boltac() {
        return game.read(s -> {
            if (s.character == null) return "No hero yet.";
            var e = game.engine();
            var ch = s.character;
            StringBuilder sb = new StringBuilder("🏪 BOLTAC'S TRADING POST\n");
            int off = (int) Math.round(100 * e.config().chaDiscountPerPoint * Math.max(0, ch.stat(Stat.CHA) - 10));
            sb.append("You have ").append(ch.gold).append(" gold").append(off > 0 ? " · CHA discount " + off + "%" : "").append("\n\n");
            sb.append("Identify: ");
            for (Model.Rarity r : Model.Rarity.values()) {
                sb.append(e.config().itemClasses.get(r.ordinal())).append(' ').append(e.identifyPrice(ch, r)).append("g  ");
            }
            sb.append("\n\nFor sale (identified, never cursed):\n");
            if (s.wishlist.isEmpty()) sb.append(" Nothing yet. Fill your wishlist: /wishlist add \"...\" common\n");
            for (Model.WishItem w : s.wishlist) {
                sb.append(' ').append(w.id()).append(". ").append(w.name()).append(" — ").append(e.buyPrice(ch, w.rarity())).append("g\n");
            }
            return sb.append("\n/buy <n>").toString();
        });
    }

    private String withItem(String args, String action) {
        long id;
        try {
            id = Long.parseLong(args.strip().replace("#", ""));
        } catch (NumberFormatException e) {
            return "Which item? /" + action + " <number> (see /inventory).";
        }
        return game.change((s, o) -> switch (action) {
            case "identify" -> game.engine().identify(s, id, Instant.now(), o);
            case "sell" -> game.engine().sell(s, id, Instant.now(), o);
            default -> game.engine().use(s, id, Instant.now(), o);
        });
    }

    private String buy(String args) {
        long id;
        try {
            id = Long.parseLong(args.strip().replace("#", ""));
        } catch (NumberFormatException e) {
            return "Which one? /buy <number> (see /boltac).";
        }
        return game.change((s, o) -> s.wishlist.stream().filter(w -> w.id() == id).findFirst()
                .map(w -> game.engine().buy(s, w, Instant.now(), o))
                .orElse("Boltac doesn't stock #" + id + ". See /boltac."));
    }

    private String hall() {
        List<Json.Node> fallen = game.tx().execute(st -> game.store().hall());
        if (fallen == null || fallen.isEmpty()) return "🏛 The Hall of the Fallen is empty. Keep it that way.";
        StringBuilder sb = new StringBuilder("🏛 THE HALL OF THE FALLEN\n");
        for (Json.Node e : fallen) {
            sb.append("\n").append(e.get("hero").text("?")).append(", Mage level ").append(e.get("level").text("?"))
                    .append(" — ").append(e.get("days").text("?")).append(" days, ").append(e.get("kills").text("0"))
                    .append(" foes slain. ").append(e.get("cause").text("")).append('.');
        }
        game.printHall(fallen);
        return sb.append("\n\nThe hall's roll is printing.").toString();
    }

    private String help() {
        return """
                ⚔ PROVING GROUNDS
                Your Todoist tasks are your spells and blades. Finish one and you earn XP and gold, train a stat, and strike the nearest monster.

                Monsters come from your Dungeon calendar: label an event Exam, Interview, Deadline or Gathering; put ! in the title for a Dragon, !! for Werdna. They appear unseen; your first hit reveals them. If one is still alive when its event starts, it strikes for its remaining HP.

                Heal and level up only at the Inn: complete your weekly "Rest at the Inn" task. Meet your Todoist daily goal to slay Murphy's Ghost.

                Overdue tasks and missed dailies hurt every night (at most 40% of your HP per night). Pushing dates later costs alignment. If you die, your tasks still earn gold for the Temple; after 14 days you turn to ashes, after 14 more you are lost.

                /status  where you stand
                /sheet  print your character sheet
                /target  list monsters, /target <n> to focus one
                /inventory  your items · /boltac  the shop
                /identify <n> · /sell <n> · /use <n> · /buy <n>
                /wishlist add "fancy coffee" common  the real rewards loot can become
                /temple  raise the dead (or /temple uncurse)
                /hall  the Hall of the Fallen
                /spells · /cast <SPELL> [target]  your magic (it refills at the Inn)
                /camp · /leave  pause the backlog for illness or travel (gold per night, 5 days a month)
                /bestiary  what you've slain · /friends  who can /bless you
                /roll <name>  create a hero
                /teach "word" stat  teach a keyword (iq, cha, pie, vit, str)
                /room <name>  cap the Inn's price
                Reply to a digest with "2 cha" to move a task's XP to another stat.""";
    }

    // ------------------------------------------------------------------ /roll

    /** A hero being rolled: name, bonus points, points spent per stat, mode. Kept in a checkpoint. */
    record Draft(String name, int bonus, Map<Stat, Integer> spent, Mode mode, long messageId) {

        String encode() {
            StringBuilder sb = new StringBuilder();
            spent.forEach((k, v) -> sb.append(k.name()).append('=').append(v).append(','));
            return name.replace("|", "") + "|" + bonus + "|" + sb + "|" + mode + "|" + messageId;
        }

        static Draft decode(String s) {
            String[] p = s.split("\\|", -1);
            Map<Stat, Integer> spent = new EnumMap<>(Stat.class);
            for (String kv : p[2].split(",")) {
                if (kv.isBlank()) continue;
                String[] x = kv.split("=");
                spent.put(Stat.valueOf(x[0]), Integer.parseInt(x[1]));
            }
            return new Draft(p[0], Integer.parseInt(p[1]), spent, Mode.valueOf(p[3]), Long.parseLong(p[4]));
        }

        int left() {
            return bonus - spent.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private void roll(long chat, String name) {
        String hero = name.strip();
        if (hero.isEmpty()) {
            tg.send(chat, "Name your Mage: /roll <name>");
            return;
        }
        if (hero.length() > 16) hero = hero.substring(0, 16);
        Status alive = game.read(s -> s.character == null ? null : s.character.status);
        if (alive != null && alive != Status.LOST) {
            tg.send(chat, alive == Status.ALIVE ? "You already have a hero. /status shows them."
                    : "Your hero is " + alive.name().toLowerCase(Locale.ROOT)
                    + ", not lost. The Temple of Cant can raise them: /temple.");
            return;
        }
        int bonus = GameEngine.rollBonus(random);
        Map<Stat, Integer> spent = new EnumMap<>(Stat.class);
        GameConfig c = game.engine().config();
        int iqNeeded = Math.max(0, c.mageMinIq - c.startStat);
        if (iqNeeded <= bonus) spent.put(Stat.IQ, iqNeeded); // the one required choice, made for you
        Draft d = new Draft(hero, bonus, spent, Mode.SOFTCORE, 0);
        Long id = tg.send(chat, rollText(d), rollKeyboard(d));
        if (id == null) return;
        Draft saved = new Draft(d.name(), d.bonus(), d.spent(), d.mode(), id);
        game.tx().executeWithoutResult(st -> game.store().setCheckpoint("roll_draft", saved.encode()));
    }

    private void onButton(Json.Node q) {
        String id = q.get("id").text();
        String data = q.get("data").text("");
        Long chat = q.get("message").get("chat").get("id").asLong();
        Long messageId = q.get("message").get("message_id").asLong();
        if (chat == null || !chat.equals(game.ownerChatId()) || !data.startsWith("roll:")) {
            tg.answerCallback(id, null);
            return;
        }
        String raw = game.tx().execute(st -> game.store().checkpoint("roll_draft").orElse(null));
        if (raw == null) {
            tg.answerCallback(id, "That roll is over. Start again with /roll <name>.");
            return;
        }
        Draft d = Draft.decode(raw);
        if (messageId == null || d.messageId() != messageId) {
            tg.answerCallback(id, "That's an old roll. Use the newest message.");
            return;
        }
        GameConfig c = game.engine().config();
        String action = data.substring(5);
        String toast = null;
        Map<Stat, Integer> spent = new EnumMap<>(Stat.class);
        spent.putAll(d.spent());
        int bonus = d.bonus();
        Mode mode = d.mode();
        switch (action) {
            case "reset" -> spent.clear();
            case "reroll" -> {
                bonus = GameEngine.rollBonus(random);
                spent.clear();
                int iqNeeded = Math.max(0, c.mageMinIq - c.startStat);
                if (iqNeeded <= bonus) spent.put(Stat.IQ, iqNeeded);
                toast = bonus >= 15 ? "A lucky roll!" : null;
            }
            case "mode" -> mode = mode == Mode.SOFTCORE ? Mode.HARDCORE : Mode.SOFTCORE;
            case "ok" -> {
                accept(id, chat, messageId, d);
                return;
            }
            default -> {
                if (action.startsWith("+")) {
                    Stat st = Stat.valueOf(action.substring(1));
                    if (d.left() <= 0) toast = "No points left.";
                    else if (c.startStat + spent.getOrDefault(st, 0) >= 18) toast = st.label + " is already 18.";
                    else spent.merge(st, 1, Integer::sum);
                }
            }
        }
        Draft next = new Draft(d.name(), bonus, spent, mode, d.messageId());
        game.tx().executeWithoutResult(st -> game.store().setCheckpoint("roll_draft", next.encode()));
        tg.answerCallback(id, toast);
        tg.edit(chat, messageId, rollText(next), rollKeyboard(next));
    }

    private void accept(String callbackId, long chat, long messageId, Draft d) {
        String problem = game.engine().checkAllocation(d.spent(), d.bonus());
        if (problem != null) {
            tg.answerCallback(callbackId, problem);
            return;
        }
        String reply = game.change((s, o) -> {
            if (s.character != null && s.character.status != Status.LOST) return "You already have a hero.";
            long heroId = game.store().nextHeroId();
            game.engine().createCharacter(s, d.name(), d.spent(), d.bonus(), d.mode(), Instant.now(), heroId, o);
            game.store().setCheckpoint("roll_draft", null);
            return null;
        });
        tg.answerCallback(callbackId, reply == null ? "Welcome to the Proving Grounds!" : reply);
        if (reply == null) {
            tg.edit(chat, messageId, rollText(d) + "\n\n✅ " + d.name() + " enters the Proving Grounds. Your card is printing.", null);
        }
    }

    private String rollText(Draft d) {
        GameConfig c = game.engine().config();
        StringBuilder sb = new StringBuilder("🎲 Rolling ").append(d.name()).append(" the Mage\n");
        sb.append("Bonus points: ").append(d.bonus()).append(d.bonus() >= 15 ? " (lucky!)" : "")
                .append(" · ").append(d.left()).append(" left\n\n");
        for (Stat st : Stat.values()) {
            int add = d.spent().getOrDefault(st, 0);
            int v = c.startStat + add;
            sb.append(String.format("%-9s %2d%s%n", st.label, v, add > 0 ? "  (+" + add + ")" : ""));
        }
        sb.append("\nMode: ").append(d.mode() == Mode.HARDCORE
                ? "Hardcore. If your hero is ever LOST, they're gone for good."
                : "Softcore. A lost hero passes 10% of their XP to the next one.");
        sb.append("\nI.Q. must be ").append(c.mageMinIq).append("+ for a Mage. Reroll as often as you like.");
        return sb.toString();
    }

    private static List<List<Button>> rollKeyboard(Draft d) {
        List<List<Button>> rows = new ArrayList<>();
        rows.add(List.of(new Button("+I.Q.", "roll:+IQ"), new Button("+CHA", "roll:+CHA"), new Button("+PIETY", "roll:+PIETY")));
        rows.add(List.of(new Button("+VIT", "roll:+VITALITY"), new Button("+STR", "roll:+STRENGTH"),
                new Button("+AGI", "roll:+AGILITY"), new Button("+LUCK", "roll:+LUCK")));
        rows.add(List.of(new Button("↺ Reset", "roll:reset"), new Button("🎲 Reroll", "roll:reroll"),
                new Button(d.mode() == Mode.HARDCORE ? "Mode: Hardcore" : "Mode: Softcore", "roll:mode")));
        rows.add(List.of(new Button(d.left() == 0 ? "✅ Accept" : "✅ Accept (" + d.left() + " left)", "roll:ok")));
        return rows;
    }
}
