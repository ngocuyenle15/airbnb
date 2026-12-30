package com.bookingservice.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.CompletableFuture;

/**
 * Hibernate (ddl-auto=update) cannot create the EXCLUDE constraint that stops double bookings in the
 * database, and the SQL files in db/migration are applied by hand. This check makes a missing
 * constraint visible in the logs. It runs after startup, in the background, and never fails it.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class BookingOverlapConstraintCheck {
    static final String CONSTRAINT_NAME = "bookings_no_date_overlap";
    private static final String EXISTS_SQL = """
            SELECT EXISTS (
                SELECT 1
                FROM pg_constraint c
                JOIN pg_class t ON t.oid = c.conrelid
                JOIN pg_namespace n ON n.oid = t.relnamespace
                WHERE c.conname = '%s' AND c.contype = 'x'
                  AND t.relname = 'bookings' AND n.nspname = 'public'
            )
            """.formatted(CONSTRAINT_NAME);

    private final DataSource dataSource;

    @EventListener(ApplicationReadyEvent.class)
    public void checkInBackground() {
        CompletableFuture.runAsync(this::check);
    }

    void check() {
        try (Connection connection = dataSource.getConnection()) {
            if (!"PostgreSQL".equalsIgnoreCase(connection.getMetaData().getDatabaseProductName())) {
                return;
            }
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery(EXISTS_SQL)) {
                if (result.next() && !result.getBoolean(1)) {
                    log.error("Database constraint {} is MISSING on public.bookings: the database will not reject "
                                    + "overlapping stays. Apply db/migration/V20261204_10_booking_overlap_exclusion_constraint.sql.",
                            CONSTRAINT_NAME);
                }
            }
        } catch (Exception exception) {
            log.warn("Could not verify database constraint {}: {}", CONSTRAINT_NAME, exception.getMessage());
        }
    }
}
