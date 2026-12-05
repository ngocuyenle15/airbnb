BEGIN;

-- 1. Backfill legacy NULL payout versions and enforce NOT NULL for JPA @Version
UPDATE public.payouts
SET version = 0
WHERE version IS NULL;

ALTER TABLE public.payouts
    ALTER COLUMN version SET DEFAULT 0,
    ALTER COLUMN version SET NOT NULL;

-- 2. Enforce idempotent refund uniqueness on (business_cause, business_cause_id)
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'uq_refunds_business_cause'
          AND conrelid = 'public.refunds'::regclass
    ) THEN
        DROP INDEX IF EXISTS public.uq_refunds_business_cause;
        ALTER TABLE public.refunds
            ADD CONSTRAINT uq_refunds_business_cause UNIQUE (business_cause, business_cause_id);
    END IF;
END $$;

COMMIT;
