BEGIN;

-- Replace non-unique index with unique constraint on (listing_id, date)
DROP INDEX IF EXISTS public.idx_availability_date;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'uq_availability_listing_date'
          AND conrelid = 'public.availability_calendar'::regclass
    ) THEN
        ALTER TABLE public.availability_calendar
            ADD CONSTRAINT uq_availability_listing_date UNIQUE (listing_id, date);
    END IF;
END $$;

COMMIT;
