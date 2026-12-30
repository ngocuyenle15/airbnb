BEGIN;

-- LIST-04: optimistic lock. The default fills existing rows; the backfill covers a column that was
-- already added without one.
ALTER TABLE public.listings
    ADD COLUMN IF NOT EXISTS version BIGINT DEFAULT 0;
UPDATE public.listings SET version = 0 WHERE version IS NULL;
ALTER TABLE public.listings
    ALTER COLUMN version SET DEFAULT 0,
    ALTER COLUMN version SET NOT NULL;

-- LIST-08: status to restore when a suspension ends (null = suspended before this column existed).
ALTER TABLE public.listings
    ADD COLUMN IF NOT EXISTS status_before_suspension VARCHAR(50);

-- USER-03: listings hidden only because the host account is blocked, and the blocked hosts.
ALTER TABLE public.listings
    ADD COLUMN IF NOT EXISTS hidden_by_host_block BOOLEAN;

CREATE TABLE IF NOT EXISTS public.blocked_hosts (
    host_id VARCHAR(255) PRIMARY KEY,
    blocked_at TIMESTAMP(6) NOT NULL
);

COMMIT;
