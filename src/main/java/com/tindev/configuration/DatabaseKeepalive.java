package com.tindev.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Best-effort database activity probe for small demo deployments. This does
 * not override a database provider's lifecycle or guarantee that a free service
 * will remain powered on.
 */
@Component
@ConditionalOnProperty(prefix = "app.database.keepalive", name = "enabled", havingValue = "true")
public class DatabaseKeepalive {
    private static final Logger log = LoggerFactory.getLogger(DatabaseKeepalive.class);

    private final JdbcTemplate jdbcTemplate;
    private volatile boolean previousCheckSucceeded = true;

    public DatabaseKeepalive(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Scheduled(
            initialDelayString = "${app.database.keepalive.initial-delay-ms:300000}",
            fixedDelayString = "${app.database.keepalive.interval-ms:300000}"
    )
    public void checkDatabaseConnection() {
        try {
            Integer result = jdbcTemplate.queryForObject("SELECT 1", Integer.class);
            if (result == null || result != 1) {
                throw new IllegalStateException("Database keepalive query returned an unexpected result");
            }
            if (!previousCheckSucceeded) {
                log.info("Database keepalive query recovered");
            }
            previousCheckSucceeded = true;
        } catch (RuntimeException exception) {
            if (previousCheckSucceeded) {
                log.warn("Database keepalive query failed; the database may be unavailable", exception);
            }
            previousCheckSucceeded = false;
        }
    }
}
