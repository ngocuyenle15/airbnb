BEGIN;

-- Drop legacy Stripe Connect constraints and orphan columns on users
ALTER TABLE public.users
    DROP CONSTRAINT IF EXISTS ukega798otqcfy9madj7e60ux77,
    DROP CONSTRAINT IF EXISTS users_stripe_account_status_check,
    DROP COLUMN IF EXISTS stripe_account_id,
    DROP COLUMN IF EXISTS stripe_account_status;

COMMIT;
