BEGIN;

-- 1. public_id used to come from the client. Recompute it from image_url for every photo.
--    URLs our upload endpoint never returns get NULL (nothing is deleted for them).
UPDATE public.rating_photos
SET public_id = substring(
    split_part(split_part(image_url, '?', 1), '#', 1)
    from '^https://res\.cloudinary\.com/[^/]+/image/upload/(?:v[0-9]+/)?(airbnb/reviews/photos/[A-Za-z0-9_-]+)(?:\.[A-Za-z0-9]+)?$')
WHERE public_id IS DISTINCT FROM substring(
    split_part(split_part(image_url, '?', 1), '#', 1)
    from '^https://res\.cloudinary\.com/[^/]+/image/upload/(?:v[0-9]+/)?(airbnb/reviews/photos/[A-Za-z0-9_-]+)(?:\.[A-Za-z0-9]+)?$');

-- 2. One asset belongs to one review. Skipped with a warning while old duplicates exist; run again after cleaning.
DO $$
BEGIN
  IF EXISTS (
    SELECT 1 FROM public.rating_photos WHERE public_id IS NOT NULL GROUP BY public_id HAVING COUNT(*) > 1
  ) THEN
    RAISE WARNING 'rating_photos has duplicate public_id values, uq_rating_photos_public_id was not created';
  ELSE
    CREATE UNIQUE INDEX IF NOT EXISTS uq_rating_photos_public_id ON public.rating_photos (public_id);
  END IF;
END $$;

COMMIT;
