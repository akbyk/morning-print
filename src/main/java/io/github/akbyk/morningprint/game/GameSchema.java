package io.github.akbyk.morningprint.game;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sql.DataSource;

/**
 * Creates and upgrades the game's tables. Runs at startup, but a failure there (Neon asleep, a
 * wrong URL) doesn't stop the app: the newspaper keeps working, and the game retries on its next
 * wake or command. /game/check shows the error.
 */
public class GameSchema {

    private static final Logger log = LoggerFactory.getLogger(GameSchema.class);

    private final DataSource dataSource;
    private volatile boolean ready;

    public GameSchema(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public synchronized void ensure() {
        if (ready) return;
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/game")
                .table("game_schema_history")
                .load()
                .migrate();
        ready = true;
    }

    public void tryAtStartup() {
        try {
            ensure();
        } catch (Exception e) {
            log.warn("Game database not ready yet ({}); the game will retry on its next wake.", e.getMessage());
        }
    }
}
