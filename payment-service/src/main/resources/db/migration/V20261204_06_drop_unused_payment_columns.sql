BEGIN;

-- Drop 7 unused/duplicate non-timestamp columns in payment_db
ALTER TABLE public.transactions
    DROP COLUMN IF EXISTS gateway_response;

ALTER TABLE public.payouts
    DROP CONSTRAINT IF EXISTS fkph49ybw0nn66lg9ow4un6psv2,
    DROP COLUMN IF EXISTS transaction_id,
    DROP COLUMN IF EXISTS payout_amount,
    DROP COLUMN IF EXISTS payout_details,
    DROP COLUMN IF EXISTS retry_count;

ALTER TABLE public.refunds
    DROP COLUMN IF EXISTS processed_by;

ALTER TABLE public.payments
    DROP COLUMN IF EXISTS amount_decimal;

COMMIT;
