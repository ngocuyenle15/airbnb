BEGIN;

-- Widen VND money columns from NUMERIC(10,2) to NUMERIC(19,2) to prevent overflow on bookings >= 100M VND
ALTER TABLE public.payouts
    ALTER COLUMN platform_fee TYPE NUMERIC(19, 2),
    ALTER COLUMN host_earnings TYPE NUMERIC(19, 2);

ALTER TABLE public.refunds
    ALTER COLUMN refund_amount TYPE NUMERIC(19, 2);

ALTER TABLE public.transactions
    ALTER COLUMN amount TYPE NUMERIC(19, 2);

COMMIT;
