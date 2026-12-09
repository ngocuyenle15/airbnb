BEGIN;

-- 1. Widen ratings.review to TEXT (matches MAX_REVIEW_LENGTH = 2000) and reviewer_avatar_url to VARCHAR(2048)
ALTER TABLE public.ratings
    ALTER COLUMN review TYPE TEXT,
    ALTER COLUMN reviewer_avatar_url TYPE VARCHAR(2048);

-- 2. Widen listing pricing & custom pricing VND columns from NUMERIC(10,2) to NUMERIC(14,2)
ALTER TABLE public.listing_pricing
    ALTER COLUMN base_price TYPE NUMERIC(14, 2),
    ALTER COLUMN weekend_price TYPE NUMERIC(14, 2),
    ALTER COLUMN cleaning_fee TYPE NUMERIC(14, 2);

ALTER TABLE public.custom_pricing
    ALTER COLUMN price TYPE NUMERIC(14, 2);

-- 3. Align platform guest service fee percentage to 15%
UPDATE public.listing_pricing
SET service_fee_percentage = 15.00
WHERE service_fee_percentage IS DISTINCT FROM 15.00;

-- 4. Enforce at most one cover photo per listing
CREATE UNIQUE INDEX IF NOT EXISTS uq_listing_cover_photo
    ON public.listing_photos (listing_id)
    WHERE is_cover = true;

COMMIT;
