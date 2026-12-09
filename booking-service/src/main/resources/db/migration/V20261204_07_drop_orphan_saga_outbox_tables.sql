BEGIN;

-- Drop orphan Saga/Outbox tables no longer referenced by booking-service
DROP TABLE IF EXISTS public.outbox_events;
DROP TABLE IF EXISTS public.saga_state;

COMMIT;
