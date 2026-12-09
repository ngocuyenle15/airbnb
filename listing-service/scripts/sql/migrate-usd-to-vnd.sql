-- =============================================================================================
-- One-off data migration: listings priced in USD -> VND (listing-service database, PostgreSQL)
-- =============================================================================================
--
-- Why: VNPAY, the only payment provider, settles VND only. Checkout refuses any other currency,
-- so a listing priced in USD can never be booked. The create-listing page used to save USD.
--
-- What it changes (only listings whose listing_pricing.currency is USD):
--   listing_pricing.base_price, cleaning_fee, weekend_price  -> amount x rate, rounded
--   custom_pricing.price (per-date prices, they use the listing's currency) -> same conversion
--   listing_pricing.currency -> 'VND', updated_at -> now()
-- Percentages (discounts, service fee) are unchanged. Existing bookings are NOT touched: they
-- live in booking-service and keep the price snapshot taken when they were made.
--
-- Safety:
--   * Dry run by default: everything runs in one transaction that is ROLLED BACK unless
--     -v apply=true. The preview shows old and new prices.
--   * Aborts (nothing changed) if a converted amount exceeds numeric(10,2) (max 99,999,999).
--   * Old values are copied to migration_usd_vnd_* backup tables; see rollback-usd-to-vnd.sql.
--   * Idempotent: migrated rows are VND afterwards, so a second run finds nothing to do.
--
-- Usage (requires psql; take a database backup first):
--   psql "$LISTING_DB_URL" -v rate=25500 -f scripts/sql/migrate-usd-to-vnd.sql                 # dry run
--   psql "$LISTING_DB_URL" -v rate=25500 -v apply=true -f scripts/sql/migrate-usd-to-vnd.sql    # apply
-- Variables:
--   rate      required. VND per 1 USD, e.g. 25500. Choosing it is a business decision.
--   round_to  optional, default 1000. Prices are rounded to a multiple of this (VND has no
--             decimals; 1 keeps exact whole dong). base_price is never rounded below round_to.
--   apply     optional, default false.
-- =============================================================================================

\set ON_ERROR_STOP on
\if :{?rate}
\else
  \echo 'ERROR: pass the exchange rate, e.g. -v rate=25500'
  \quit
\endif
\if :{?round_to}
\else
  \set round_to 1000
\endif
\if :{?apply}
\else
  \set apply false
\endif

SELECT (:'rate'::numeric > 0 AND :'round_to'::numeric >= 1) AS params_ok
\gset
\if :params_ok
\else
  \echo 'ERROR: rate must be > 0 and round_to >= 1'
  \quit
\endif

BEGIN;

-- MIGRATION-CORE-START (portable SQL; also exercised by UsdToVndMigrationScriptTest on H2)

CREATE TABLE IF NOT EXISTS migration_usd_vnd_pricing_backup (
    pricing_id    UUID PRIMARY KEY,
    listing_id    UUID NOT NULL,
    base_price    NUMERIC(10, 2) NOT NULL,
    cleaning_fee  NUMERIC(10, 2),
    weekend_price NUMERIC(10, 2),
    currency      VARCHAR(3) NOT NULL,
    rate          NUMERIC(18, 6) NOT NULL,
    migrated_at   TIMESTAMP NOT NULL
);

CREATE TABLE IF NOT EXISTS migration_usd_vnd_custom_backup (
    custom_pricing_id UUID PRIMARY KEY,
    listing_id        UUID NOT NULL,
    price             NUMERIC(10, 2) NOT NULL,
    migrated_at       TIMESTAMP NOT NULL
);

-- Converted amounts that would not fit numeric(10,2). Must be 0 before anything is written.
SELECT (
    (SELECT COUNT(*) FROM listing_pricing p
      WHERE UPPER(p.currency) = 'USD'
        AND (ROUND(p.base_price * :rate / :round_to) * :round_to >= 100000000
          OR ROUND(COALESCE(p.cleaning_fee, 0) * :rate / :round_to) * :round_to >= 100000000
          OR ROUND(COALESCE(p.weekend_price, 0) * :rate / :round_to) * :round_to >= 100000000))
  + (SELECT COUNT(*) FROM custom_pricing c
      WHERE c.listing_id IN (SELECT p.listing_id FROM listing_pricing p WHERE UPPER(p.currency) = 'USD')
        AND ROUND(c.price * :rate / :round_to) * :round_to >= 100000000)) > 0 AS has_overflow
\gset

-- MIGRATION-ABORT-ON-OVERFLOW
\if :has_overflow
  \echo 'ABORTED: some converted prices exceed 99,999,999 VND (numeric(10,2)). Nothing was changed.'
  SELECT p.listing_id, p.base_price, p.cleaning_fee, p.weekend_price
    FROM listing_pricing p
   WHERE UPPER(p.currency) = 'USD'
     AND (ROUND(p.base_price * :rate / :round_to) * :round_to >= 100000000
       OR ROUND(COALESCE(p.cleaning_fee, 0) * :rate / :round_to) * :round_to >= 100000000
       OR ROUND(COALESCE(p.weekend_price, 0) * :rate / :round_to) * :round_to >= 100000000);
  ROLLBACK;
  \quit
\endif

INSERT INTO migration_usd_vnd_pricing_backup
    (pricing_id, listing_id, base_price, cleaning_fee, weekend_price, currency, rate, migrated_at)
SELECT p.pricing_id, p.listing_id, p.base_price, p.cleaning_fee, p.weekend_price, p.currency,
       :rate, CURRENT_TIMESTAMP
  FROM listing_pricing p
 WHERE UPPER(p.currency) = 'USD';

INSERT INTO migration_usd_vnd_custom_backup (custom_pricing_id, listing_id, price, migrated_at)
SELECT c.custom_pricing_id, c.listing_id, c.price, CURRENT_TIMESTAMP
  FROM custom_pricing c
 WHERE c.listing_id IN (SELECT p.listing_id FROM listing_pricing p WHERE UPPER(p.currency) = 'USD');

-- Per-date prices first: they are selected through the listing's currency, which changes below.
UPDATE custom_pricing
   SET price = ROUND(price * :rate / :round_to) * :round_to
 WHERE listing_id IN (SELECT p.listing_id FROM listing_pricing p WHERE UPPER(p.currency) = 'USD');

UPDATE listing_pricing
   SET base_price    = GREATEST(ROUND(base_price * :rate / :round_to) * :round_to, :round_to),
       cleaning_fee  = ROUND(cleaning_fee * :rate / :round_to) * :round_to,
       weekend_price = ROUND(weekend_price * :rate / :round_to) * :round_to,
       currency      = 'VND',
       updated_at    = CURRENT_TIMESTAMP
 WHERE UPPER(currency) = 'USD';

-- MIGRATION-CORE-END

-- Preview of what changed in this run (old values from the backup tables).
SELECT b.listing_id,
       b.base_price    AS old_base_usd,
       p.base_price    AS new_base_vnd,
       b.cleaning_fee  AS old_cleaning_usd,
       p.cleaning_fee  AS new_cleaning_vnd,
       b.weekend_price AS old_weekend_usd,
       p.weekend_price AS new_weekend_vnd
  FROM migration_usd_vnd_pricing_backup b
  JOIN listing_pricing p ON p.pricing_id = b.pricing_id
 WHERE b.migrated_at = CURRENT_TIMESTAMP
 ORDER BY b.listing_id;

SELECT (SELECT COUNT(*) FROM migration_usd_vnd_pricing_backup WHERE migrated_at = CURRENT_TIMESTAMP)
           AS listings_converted,
       (SELECT COUNT(*) FROM migration_usd_vnd_custom_backup WHERE migrated_at = CURRENT_TIMESTAMP)
           AS custom_prices_converted;

\if :apply
  COMMIT;
  \echo 'APPLIED. Old values are in migration_usd_vnd_pricing_backup / migration_usd_vnd_custom_backup.'
\else
  ROLLBACK;
  \echo 'DRY RUN: rolled back, nothing was changed. Re-run with -v apply=true to apply.'
\endif
