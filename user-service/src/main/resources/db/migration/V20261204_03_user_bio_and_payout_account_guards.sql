BEGIN;

-- 1. Widen users.bio from VARCHAR(255) to TEXT to match @Size(max = 1000)
ALTER TABLE public.users
    ALTER COLUMN bio TYPE TEXT;

-- 2. Add optimistic locking version column on host_payout_accounts
ALTER TABLE public.host_payout_accounts
    ADD COLUMN IF NOT EXISTS version BIGINT NOT NULL DEFAULT 0;

-- 3. Enforce at most one default payout account per host
CREATE UNIQUE INDEX IF NOT EXISTS uq_host_payout_accounts_default
    ON public.host_payout_accounts (host_id)
    WHERE is_default = true;

COMMIT;
