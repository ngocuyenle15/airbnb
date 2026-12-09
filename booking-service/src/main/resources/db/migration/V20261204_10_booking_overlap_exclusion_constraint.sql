BEGIN;

-- 1. Widen VND money columns on bookings & booking_complaints to NUMERIC(14,2)
ALTER TABLE public.bookings
    ALTER COLUMN nightly_price TYPE NUMERIC(14, 2),
    ALTER COLUMN accommodation_subtotal TYPE NUMERIC(14, 2),
    ALTER COLUMN cleaning_fee TYPE NUMERIC(14, 2),
    ALTER COLUMN service_fee TYPE NUMERIC(14, 2),
    ALTER COLUMN taxes TYPE NUMERIC(14, 2);

ALTER TABLE public.booking_complaints
    ALTER COLUMN refund_amount TYPE NUMERIC(14, 2);

-- 2. Enforce DB-level anti-double-booking exclusion constraint on active stay statuses
CREATE EXTENSION IF NOT EXISTS btree_gist;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'bookings_no_date_overlap'
          AND conrelid = 'public.bookings'::regclass
    ) THEN
        ALTER TABLE public.bookings
            ADD CONSTRAINT bookings_no_date_overlap
            EXCLUDE USING gist (
                listing_id WITH =,
                daterange(check_in_date, check_out_date, '[)') WITH &&
            )
            WHERE (status IN ('CONFIRMED', 'CHECKED_IN', 'CHECKED_OUT'));
    END IF;
END $$;

COMMIT;
