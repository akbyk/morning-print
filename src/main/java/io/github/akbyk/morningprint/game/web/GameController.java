package io.github.akbyk.morningprint.game.web;

import io.github.akbyk.morningprint.game.GameProperties;
import io.github.akbyk.morningprint.game.GameService;
import io.github.akbyk.morningprint.game.Json;
import io.github.akbyk.morningprint.game.telegram.GameBot;
import io.github.akbyk.morningprint.game.telegram.TelegramApi;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * GET /wake: cron-job.org calls this four times a day (with ?token=...), the app catches up.
 * POST /game/telegram: the game bot's webhook (checked with Telegram's secret header instead).
 * GET /game/sheet.png: your current sheet, to look at in a browser.
 * GET /game/check and /game/test-print: for setting up (both need ?token=...).
 */
@RestController
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameController {

    private static final Logger log = LoggerFactory.getLogger(GameController.class);

    private final GameService game;
    private final GameBot bot;
    private final TelegramApi telegram;
    private final GameProperties props;
    private final io.github.akbyk.morningprint.game.SetupCheck setup;

    public GameController(GameService game, GameBot bot, TelegramApi telegram, GameProperties props,
                          io.github.akbyk.morningprint.game.SetupCheck setup) {
        this.game = game;
        this.bot = bot;
        this.telegram = telegram;
        this.props = props;
        this.setup = setup;
    }

    @GetMapping(value = "/wake", produces = MediaType.TEXT_PLAIN_VALUE)
    public String wake() {
        return game.wake("cron").summary();
    }

    @PostMapping("/game/telegram")
    public ResponseEntity<Void> webhook(@RequestBody(required = false) String body,
                                        @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secret) {
        String expected = props.telegram() == null ? null : props.telegram().secret();
        if (expected == null || secret == null
                || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), secret.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (body != null && !body.isBlank()) {
            try {
                bot.handle(Json.parse(body));
            } catch (Exception e) {
                log.warn("Bad webhook body: {}", e.getMessage());
            }
        }
        return ResponseEntity.ok().build(); // always 200, or Telegram retries forever
    }

    /** Open in a browser while setting up: what works and what to fix. */
    @GetMapping(value = "/game/check", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String check() {
        return setup.report();
    }

    /** Prints a test slip right away through the broker. */
    @GetMapping(value = "/game/test-print", produces = MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8")
    public String testPrint() {
        return setup.testPrint();
    }

    @GetMapping(value = "/game/sheet.png", produces = MediaType.IMAGE_PNG_VALUE)
    public ResponseEntity<byte[]> sheet() {
        byte[] png = game.previewSheet();
        return png == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(png);
    }

    /**
     * On every start (a free host starts on demand): point the webhook here, then catch up.
     * Catching up at startup matters: if cron-job.org gives up while the app boots, the wake still happens.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onStart() {
        Thread.ofVirtual().name("game-startup").start(() -> {
            try {
                GameProperties.Telegram t = props.telegram();
                if (telegram.isConfigured() && t.publicUrl() != null && !t.publicUrl().isBlank()) {
                    String base = t.publicUrl().endsWith("/") ? t.publicUrl().substring(0, t.publicUrl().length() - 1) : t.publicUrl();
                    telegram.setWebhook(base + "/game/telegram", t.secret());
                    telegram.setCommands(GameBot.COMMANDS);
                }
                game.wake("startup");
            } catch (Exception e) {
                log.warn("Startup catch-up failed: {}", e.toString());
            }
        });
    }
}
