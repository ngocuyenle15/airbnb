BEGIN;

-- Drop unused wishlist_categories.is_default column (always false in prod)
ALTER TABLE public.wishlist_categories
    DROP COLUMN IF EXISTS is_default;

COMMIT;
