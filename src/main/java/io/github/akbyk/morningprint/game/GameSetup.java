package io.github.akbyk.morningprint.game;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import io.github.akbyk.morningprint.config.BriefProperties;
import io.github.akbyk.morningprint.game.engine.GameConfig;
import io.github.akbyk.morningprint.game.engine.GameEngine;
import io.github.akbyk.morningprint.game.print.GameSlips;
import io.github.akbyk.morningprint.game.print.QuietHours;
import io.github.akbyk.morningprint.game.store.DatabaseUrl;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.time.LocalTime;

/**
 * Wires up Proving Grounds when {@code game.enabled=true}. The database is set up here by hand
 * (not by Spring Boot's auto-configuration) so the newspaper keeps starting fine without one.
 */
@Configuration
@ConditionalOnProperty(prefix = "game", name = "enabled", havingValue = "true")
public class GameSetup {

    /** Every balance number of the game, bound from game.rules.* in application.yml. */
    @Bean
    @ConfigurationProperties("game.rules")
    public GameConfig gameConfig() {
        return new GameConfig();
    }

    @Bean
    public GameEngine gameEngine(GameConfig config) {
        return new GameEngine(config);
    }

    @Bean(destroyMethod = "close")
    public HikariDataSource gameDataSource(GameProperties props) {
        GameProperties.Database db = props.database();
        if (db == null) throw new IllegalStateException("game.enabled is true but game.database.url is missing");
        DatabaseUrl url = DatabaseUrl.parse(db.url(), db.username(), db.password());
        HikariConfig hc = new HikariConfig();
        hc.setJdbcUrl(url.jdbcUrl());
        if (url.username() != null) hc.setUsername(url.username());
        if (url.password() != null) hc.setPassword(url.password());
        hc.setPoolName("game");
        // Few, short-lived connections: Neon's free tier suspends when nobody is connected.
        hc.setMaximumPoolSize(3);
        hc.setMinimumIdle(0);
        hc.setIdleTimeout(60_000);
        hc.setMaxLifetime(300_000);
        hc.setConnectionTimeout(30_000);
        // Don't fail the whole app (and the newspaper) if the database can't be reached at startup.
        hc.setInitializationFailTimeout(-1);
        return new HikariDataSource(hc);
    }

    @Bean
    public GameSchema gameSchema(DataSource gameDataSource) {
        GameSchema schema = new GameSchema(gameDataSource);
        schema.tryAtStartup();
        return schema;
    }

    @Bean
    public JdbcClient gameJdbc(DataSource gameDataSource) {
        return JdbcClient.create(gameDataSource);
    }

    @Bean
    public TransactionTemplate gameTx(DataSource gameDataSource) {
        return new TransactionTemplate(new DataSourceTransactionManager(gameDataSource));
    }

    @Bean
    public GameSlips gameSlips(BriefProperties brief) {
        return new GameSlips(brief.zone());
    }

    @Bean
    public QuietHours quietHours(GameProperties props, BriefProperties brief) {
        GameProperties.Print p = props.print();
        String start = p == null || p.quietStart() == null ? "23:00" : p.quietStart();
        String end = p == null || p.quietEnd() == null ? "08:00" : p.quietEnd();
        return new QuietHours(LocalTime.parse(start), LocalTime.parse(end), brief.zone());
    }
}
