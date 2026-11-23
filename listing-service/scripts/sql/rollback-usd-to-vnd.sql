-- =============================================================================================
-- Rollback of migrate-usd-to-vnd.sql (listing-service database, PostgreSQL)
-- =============================================================================================
-- Restores the USD prices saved in the migration_usd_vnd_* backup tables and removes the
-- restored rows from them. Prices a host edited AFTER the migration are overwritten too, so run
-- this soon after the migration, or restrict it with -v since='2026-11-24 10:00'.
--
--   psql "$LISTING_DB_URL" -f scripts/sql/rollback-usd-to-vnd.sql                    # dry run
--   psql "$LISTING_DB_URL" -v apply=true -f scripts/sql/rollback-usd-to-vnd.sql      # apply
-- =============================================================================================

\set ON_ERROR_STOP on
\if :{?apply}
\else
  \set apply false
\endif
\if :{?since}
\else
  \set since '1970-01-01'
\endif

BEGIN;

UPDATE custom_pricing c
   SET price = b.price
  FROM migration_usd_vnd_custom_backup b
 WHERE b.custom_pricing_id = c.custom_pricing_id
   AND b.migrated_at >= :'since'::timestamp;

UPDATE listing_pricing p
   SET base_price    = b.base_price,
       cleaning_fee  = b.cleaning_fee,
       weekend_price = b.weekend_price,
       currency      = b.currency,
       updated_at    = CURRENT_TIMESTAMP
  FROM migration_usd_vnd_pricing_backup b
 WHERE b.pricing_id = p.pricing_id
   AND b.migrated_at >= :'since'::timestamp;

SELECT (SELECT COUNT(*) FROM migration_usd_vnd_pricing_backup WHERE migrated_at >= :'since'::timestamp)
           AS listings_restored,
       (SELECT COUNT(*) FROM migration_usd_vnd_custom_backup WHERE migrated_at >= :'since'::timestamp)
           AS custom_prices_restored;

DELETE FROM migration_usd_vnd_custom_backup WHERE migrated_at >= :'since'::timestamp;
DELETE FROM migration_usd_vnd_pricing_backup WHERE migrated_at >= :'since'::timestamp;

\if :apply
  COMMIT;
  \echo 'ROLLED BACK the USD -> VND migration.'
\else
  ROLLBACK;
  \echo 'DRY RUN: nothing was changed. Re-run with -v apply=true to restore.'
\endif
