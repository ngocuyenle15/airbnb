package com.listingservice.migration;

import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.entity.CustomPricing;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPricing;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the portable core of scripts/sql/migrate-usd-to-vnd.sql (between the MIGRATION-CORE
 * markers, psql meta-commands stripped) against the real schema on H2 in PostgreSQL mode.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UsdToVndMigrationScriptTest {

    private static final Path SCRIPT = Path.of("scripts", "sql", "migrate-usd-to-vnd.sql");

    @Autowired
    private EntityManager entityManager;
    @Autowired
    private DataSource dataSource;

    private int sequence;

    private Listing persistListing(String currency, String basePrice, String cleaningFee, String weekendPrice) {
        Listing listing = Listing.builder()
                .hostId("host-1").title("Listing " + (++sequence)).description("desc")
                .propertyType(PropertyType.APARTMENT).roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(1).numBeds(1).numBathrooms(BigDecimal.ONE).maxGuests(2)
                .address("1 street").city("Ha Noi").country("Vietnam")
                .latitude(new BigDecimal("21.0285")).longitude(new BigDecimal("105.8542"))
                .status(ListingStatus.ACTIVE).instantBook(false)
                .build();
        listing.setCancellationPolicyCode("FLEXIBLE");
        listing.setPricing(ListingPricing.builder().listing(listing).currency(currency)
                .basePrice(new BigDecimal(basePrice))
                .cleaningFee(cleaningFee == null ? null : new BigDecimal(cleaningFee))
                .weekendPrice(weekendPrice == null ? null : new BigDecimal(weekendPrice))
                .build());
        entityManager.persist(listing);
        return listing;
    }

    private UUID persistCustomPrice(Listing listing, String price) {
        CustomPricing custom = CustomPricing.builder().listing(listing)
                .date(LocalDate.of(2026, 12, 24)).price(new BigDecimal(price)).build();
        entityManager.persist(custom);
        return custom.getCustomPricingId();
    }

    /** Executes the core; returns the value of the overflow check (has_overflow). */
    private boolean runCore(String rate, String roundTo, boolean stopOnOverflow) throws IOException {
        entityManager.flush();
        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        boolean hasOverflow = false;
        for (String statement : coreStatements(rate, roundTo)) {
            if (statement.startsWith("CREATE TABLE")) {
                // H2 commits the open transaction on DDL (PostgreSQL does not), which would leak
                // this test's rows into other tests. Run DDL on a separate auto-commit session.
                try (Connection ddl = dataSource.getConnection(); Statement stmt = ddl.createStatement()) {
                    stmt.execute(statement);
                } catch (SQLException exception) {
                    throw new IllegalStateException(exception);
                }
                continue;
            }
            if (statement.contains("AS has_overflow")) {
                hasOverflow = Boolean.TRUE.equals(jdbc.queryForObject(statement, Boolean.class));
                if (hasOverflow && stopOnOverflow) break;
                continue;
            }
            jdbc.execute(statement);
        }
        entityManager.clear();
        return hasOverflow;
    }

    private static List<String> coreStatements(String rate, String roundTo) throws IOException {
        List<String> lines = Files.readAllLines(SCRIPT, StandardCharsets.UTF_8);
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inCore = false;
        boolean inAbortBlock = false;
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.startsWith("-- MIGRATION-CORE-START")) { inCore = true; continue; }
            if (trimmed.startsWith("-- MIGRATION-CORE-END")) break;
            if (!inCore) continue;
            // The psql abort block only runs when the overflow check is true.
            if (trimmed.startsWith("-- MIGRATION-ABORT-ON-OVERFLOW")) { inAbortBlock = true; continue; }
            if (inAbortBlock) {
                if (trimmed.equals("\\endif")) inAbortBlock = false;
                continue;
            }
            if (trimmed.startsWith("--") || trimmed.isEmpty()) continue;
            if (trimmed.startsWith("\\")) {
                // A psql meta-command (\gset) terminates the statement in the buffer.
                flush(current, statements);
                continue;
            }
            current.append(line.replace(":round_to", roundTo).replace(":rate", rate)).append('\n');
            if (trimmed.endsWith(";")) flush(current, statements);
        }
        flush(current, statements);
        return statements;
    }

    private static void flush(StringBuilder current, List<String> statements) {
        String sql = current.toString().trim();
        if (sql.endsWith(";")) sql = sql.substring(0, sql.length() - 1);
        if (!sql.isEmpty()) statements.add(sql);
        current.setLength(0);
    }

    private ListingPricing pricingOf(Listing listing) {
        return entityManager.find(Listing.class, listing.getListingId()).getPricing();
    }

    @Test
    void convertsUsdListingsAndTheirDatePricesOnly() throws IOException {
        Listing usd = persistListing("USD", "100.00", "5.00", null);
        UUID customId = persistCustomPrice(usd, "120.00");
        Listing vnd = persistListing("VND", "800000.00", "0.00", null);
        UUID vndCustomId = persistCustomPrice(vnd, "900000.00");

        assertThat(runCore("25500", "1000", true)).isFalse();

        ListingPricing converted = pricingOf(usd);
        assertThat(converted.getCurrency()).isEqualTo("VND");
        assertThat(converted.getBasePrice()).isEqualByComparingTo("2550000");
        assertThat(converted.getCleaningFee()).isEqualByComparingTo("128000"); // 127,500 rounded
        assertThat(converted.getWeekendPrice()).isNull();
        assertThat(entityManager.find(CustomPricing.class, customId).getPrice()).isEqualByComparingTo("3060000");

        assertThat(pricingOf(vnd).getBasePrice()).isEqualByComparingTo("800000");
        assertThat(entityManager.find(CustomPricing.class, vndCustomId).getPrice()).isEqualByComparingTo("900000");

        JdbcTemplate jdbc = new JdbcTemplate(dataSource);
        assertThat(jdbc.queryForObject(
                "SELECT base_price FROM migration_usd_vnd_pricing_backup WHERE listing_id = ?",
                BigDecimal.class, usd.getListingId())).isEqualByComparingTo("100");
        assertThat(jdbc.queryForObject(
                "SELECT price FROM migration_usd_vnd_custom_backup WHERE custom_pricing_id = ?",
                BigDecimal.class, customId)).isEqualByComparingTo("120");
    }

    @Test
    void secondRunChangesNothing() throws IOException {
        Listing usd = persistListing("USD", "100.00", null, "150.00");
        runCore("25500", "1000", true);
        runCore("25500", "1000", true);

        ListingPricing pricing = pricingOf(usd);
        assertThat(pricing.getBasePrice()).isEqualByComparingTo("2550000");
        assertThat(pricing.getWeekendPrice()).isEqualByComparingTo("3825000");
        assertThat(new JdbcTemplate(dataSource).queryForObject(
                "SELECT COUNT(*) FROM migration_usd_vnd_pricing_backup", Integer.class)).isEqualTo(1);
    }

    @Test
    void detectsAmountsThatWouldOverflowNumeric10_2() throws IOException {
        Listing expensive = persistListing("USD", "4000.00", null, null); // 102,000,000 VND

        assertThat(runCore("25500", "1000", true)).isTrue();
        assertThat(pricingOf(expensive).getCurrency()).isEqualTo("USD");
        assertThat(pricingOf(expensive).getBasePrice()).isEqualByComparingTo("4000");
    }

    @Test
    void neverRoundsTheNightlyPriceDownToZero() throws IOException {
        Listing cheap = persistListing("USD", "0.01", null, null); // 255 VND -> 0 when rounded

        runCore("25500", "1000", true);

        assertThat(pricingOf(cheap).getBasePrice()).isEqualByComparingTo("1000");
    }
}
