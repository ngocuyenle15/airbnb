BEGIN;

-- 1. Drop 4 unused/orphan/write-only tables in payment_db
DROP TABLE IF EXISTS public.stripe_webhook_events;
DROP TABLE IF EXISTS public.platform_fees;

-- Detach FK and drop transactions.payment_method_id before dropping payment_methods
ALTER TABLE public.transactions
    DROP CONSTRAINT IF EXISTS fk566q0xeai5k115ya39d776f3w,
    DROP COLUMN IF EXISTS payment_method_id;
DROP TABLE IF EXISTS public.payment_methods;

DROP TABLE IF EXISTS public.payment_audit_logs;

-- 2. Drop legacy Stripe constraint, index, and 5 orphan columns on payments
DROP INDEX IF EXISTS public.idx_payments_pi;
ALTER TABLE public.payments
    DROP CONSTRAINT IF EXISTS ukpuc8mkpduwb4ws7khxcoo0s3t,
    DROP COLUMN IF EXISTS client_secret,
    DROP COLUMN IF EXISTS host_stripe_account_id,
    DROP COLUMN IF EXISTS stripe_charge_id,
    DROP COLUMN IF EXISTS stripe_event_id,
    DROP COLUMN IF EXISTS stripe_payment_intent_id;

-- 3. Drop legacy Stripe constraint, index, and 3 orphan columns on payouts
DROP INDEX IF EXISTS public.idx_payouts_stripe_transfer;
ALTER TABLE public.payouts
    DROP CONSTRAINT IF EXISTS uk9er5woc2gw7b0pqhrra9g0rwy,
    DROP COLUMN IF EXISTS host_stripe_account_id,
    DROP COLUMN IF EXISTS stripe_transfer_id,
    DROP COLUMN IF EXISTS stripe_transfer_reversal_id;

COMMIT;
