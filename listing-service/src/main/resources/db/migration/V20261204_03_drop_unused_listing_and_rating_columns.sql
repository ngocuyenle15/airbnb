BEGIN;

-- Drop 3 unused non-timestamp columns in listing_db (shared by listing-service & rating-service)
ALTER TABLE public.ratings
    DROP COLUMN IF EXISTS reviewer_location;

ALTER TABLE public.amenities
    DROP COLUMN IF EXISTS icon_url;

ALTER TABLE public.listings
    DROP COLUMN IF EXISTS suspension_reason;

COMMIT;
