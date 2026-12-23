package io.github.akbyk.morningprint.source;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;

/**
 * Remembers small things between prints, like the last /pepper page. A free host forgets its files
 * whenever it sleeps, so this uses the database when there is one (its own schema, apart from the
 * game's tables) and data/bookmarks.properties when there isn't.
 */
@Component
public class Bookmarks {

    private final DataSource database;
    private final Path file;
    private boolean tableReady;

    @org.springframework.beans.factory.annotation.Autowired
    public Bookmarks(ObjectProvider<DataSource> database) {
        this(database.getIfAvailable(), Path.of("data", "bookmarks.properties"));
    }

    public Bookmarks(DataSource database, Path file) {
        this.database = database;
        this.file = file;
    }

    public synchronized Optional<String> get(String name) {
        if (database == null) return Optional.ofNullable(load().getProperty(name));
        return jdbc().sql("SELECT value FROM morning_print.bookmark WHERE name = ?").param(name).query(String.class).optional();
    }

    public synchronized void put(String name, String value) {
        if (database != null) {
            jdbc().sql("INSERT INTO morning_print.bookmark (name, value) VALUES (?, ?) "
                    + "ON CONFLICT (name) DO UPDATE SET value = EXCLUDED.value").params(name, value).update();
            return;
        }
        Properties p = load();
        p.setProperty(name, value);
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try (Writer w = Files.newBufferedWriter(file)) {
                p.store(w, "Where /pepper is");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private JdbcClient jdbc() {
        JdbcClient jdbc = JdbcClient.create(database);
        if (!tableReady) {
            jdbc.sql("CREATE SCHEMA IF NOT EXISTS morning_print").update();
            jdbc.sql("CREATE TABLE IF NOT EXISTS morning_print.bookmark (name text PRIMARY KEY, value text NOT NULL)").update();
            tableReady = true;
        }
        return jdbc;
    }

    private Properties load() {
        Properties p = new Properties();
        if (Files.exists(file)) {
            try (Reader r = Files.newBufferedReader(file)) {
                p.load(r);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return p;
    }
}
