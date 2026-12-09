BEGIN;

-- Drop unused write-only column on bookings
ALTER TABLE public.bookings
    DROP COLUMN IF EXISTS host_payout_eligible;

COMMIT;
