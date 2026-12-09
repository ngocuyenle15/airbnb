BEGIN;

-- Enforce referential integrity from booking child tables to bookings(booking_id)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_booking_cancellation_quotes_booking') THEN
        ALTER TABLE public.booking_cancellation_quotes
            ADD CONSTRAINT fk_booking_cancellation_quotes_booking
            FOREIGN KEY (booking_id) REFERENCES public.bookings (booking_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_host_cancellation_quotes_booking') THEN
        ALTER TABLE public.host_cancellation_quotes
            ADD CONSTRAINT fk_host_cancellation_quotes_booking
            FOREIGN KEY (booking_id) REFERENCES public.bookings (booking_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_host_penalties_booking') THEN
        ALTER TABLE public.host_penalties
            ADD CONSTRAINT fk_host_penalties_booking
            FOREIGN KEY (booking_id) REFERENCES public.bookings (booking_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_booking_complaints_booking') THEN
        ALTER TABLE public.booking_complaints
            ADD CONSTRAINT fk_booking_complaints_booking
            FOREIGN KEY (booking_id) REFERENCES public.bookings (booking_id);
    END IF;

    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_refund_outbox_booking') THEN
        ALTER TABLE public.refund_outbox
            ADD CONSTRAINT fk_refund_outbox_booking
            FOREIGN KEY (booking_id) REFERENCES public.bookings (booking_id);
    END IF;
END $$;

COMMIT;
