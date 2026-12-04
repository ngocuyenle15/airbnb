BEGIN;

-- Drop 3 unused/dead user tables (entities & repositories removed from user-service)
DROP TABLE IF EXISTS public.emergency_contacts;
DROP TABLE IF EXISTS public.user_addresses;
DROP TABLE IF EXISTS public.user_preferences;

COMMIT;
