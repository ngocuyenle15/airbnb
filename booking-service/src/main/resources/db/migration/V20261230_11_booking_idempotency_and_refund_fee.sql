-- Safe to run more than once, before or after the service starts with ddl-auto=update.

-- C2: checkout idempotency key, unique per guest (NULL for bookings created without a key).
ALTER TABLE public.bookings
    ADD COLUMN IF NOT EXISTS idempotency_key VARCHAR(255);

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'uk_bookings_guest_idempotency_key'
          AND conrelid = 'public.bookings'::regclass
    ) THEN
        ALTER TABLE public.bookings
            ADD CONSTRAINT uk_bookings_guest_idempotency_key UNIQUE (guest_id, idempotency_key);
    END IF;
END $$;

-- C1: platform fee part of a refund. NULL on rows written before this column existed means 0.
ALTER TABLE public.refund_outbox
    ADD COLUMN IF NOT EXISTS platform_fee_refund_amount NUMERIC(19, 2);

-- C3/C4/C5: refunds are now looked up per booking on every booking read.
CREATE INDEX IF NOT EXISTS idx_refund_outbox_booking
    ON public.refund_outbox (booking_id);
