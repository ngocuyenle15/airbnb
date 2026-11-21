ALTER TABLE payments
    ALTER COLUMN client_secret DROP NOT NULL,
    ALTER COLUMN stripe_payment_intent_id DROP NOT NULL;

ALTER TABLE payouts
    DROP CONSTRAINT IF EXISTS payouts_status_check;

ALTER TABLE payouts
    ADD CONSTRAINT payouts_status_check CHECK (
        status::text = ANY (ARRAY[
            'PENDING_CHECKIN',
            'SCHEDULED',
            'PROCESSING',
            'COMPLETED',
            'FAILED',
            'RETRY',
            'CANCELLED',
            'REVERSED',
            'READY_FOR_SETTLEMENT',
            'SETTLED_EXTERNALLY',
            'ON_HOLD',
            'ADJUSTMENT_REQUIRED'
        ])
    );

