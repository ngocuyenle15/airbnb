-- Refund dispatch tracking (PAY-01..PAY-05). Idempotent; matches the columns Hibernate adds with ddl-auto=update.
BEGIN;

ALTER TABLE public.refunds
    ADD COLUMN IF NOT EXISTS version BIGINT DEFAULT 0,
    -- part of refund_amount taken from the platform fee; NULL = 0
    ADD COLUMN IF NOT EXISTS platform_fee_refund_amount NUMERIC(19, 2),
    -- vnp_RequestId of the current attempt; on a PENDING row it marks a queued, never-sent refund
    ADD COLUMN IF NOT EXISTS provider_request_id VARCHAR(64),
    ADD COLUMN IF NOT EXISTS dispatched_at TIMESTAMP(6),
    ADD COLUMN IF NOT EXISTS stuck_alerted_at TIMESTAMP(6);

UPDATE public.refunds SET version = 0 WHERE version IS NULL;

ALTER TABLE public.refunds
    ALTER COLUMN version SET DEFAULT 0,
    ALTER COLUMN version SET NOT NULL;

COMMIT;
