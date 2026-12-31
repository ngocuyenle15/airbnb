-- Smart Price Suggestion v2 alignment:
-- 1. Migrate any legacy SHARED_ROOM listings to PRIVATE_ROOM before removing SHARED_ROOM from enum.
-- 2. Add canonical `code` column to `amenities`, backfill existing seeded amenities,
--    and insert missing ML-required amenities (Balcony, Elevator, Gym).

UPDATE public.listings
SET room_type = 'PRIVATE_ROOM'
WHERE room_type = 'SHARED_ROOM';

ALTER TABLE public.amenities
    ADD COLUMN IF NOT EXISTS code VARCHAR(64);

-- Backfill canonical codes for existing seeded amenities (case-insensitive match)
UPDATE public.amenities SET code = 'WIFI'                WHERE code IS NULL AND LOWER(name) = LOWER('Wi-Fi');
UPDATE public.amenities SET code = 'TV'                  WHERE code IS NULL AND LOWER(name) = LOWER('TV');
UPDATE public.amenities SET code = 'KITCHEN'             WHERE code IS NULL AND LOWER(name) = LOWER('Kitchen');
UPDATE public.amenities SET code = 'WASHER'              WHERE code IS NULL AND LOWER(name) = LOWER('Washer');
UPDATE public.amenities SET code = 'PARKING_FREE'        WHERE code IS NULL AND LOWER(name) = LOWER('Free parking on premises');
UPDATE public.amenities SET code = 'PARKING_PAID'        WHERE code IS NULL AND LOWER(name) = LOWER('Paid parking on premises');
UPDATE public.amenities SET code = 'AIR_CONDITIONING'    WHERE code IS NULL AND LOWER(name) = LOWER('Air conditioning');
UPDATE public.amenities SET code = 'WORKSPACE'           WHERE code IS NULL AND LOWER(name) = LOWER('Dedicated workspace');
UPDATE public.amenities SET code = 'POOL'                WHERE code IS NULL AND LOWER(name) = LOWER('Pool');
UPDATE public.amenities SET code = 'HOT_TUB'             WHERE code IS NULL AND LOWER(name) = LOWER('Hot tub');
UPDATE public.amenities SET code = 'PATIO'               WHERE code IS NULL AND LOWER(name) = LOWER('Patio');
UPDATE public.amenities SET code = 'BBQ_GRILL'           WHERE code IS NULL AND LOWER(name) = LOWER('BBQ grill');
UPDATE public.amenities SET code = 'OUTDOOR_DINING'      WHERE code IS NULL AND LOWER(name) = LOWER('Outdoor dining area');
UPDATE public.amenities SET code = 'FIRE_PIT'            WHERE code IS NULL AND LOWER(name) = LOWER('Fire pit');
UPDATE public.amenities SET code = 'EXERCISE_EQUIPMENT'  WHERE code IS NULL AND LOWER(name) = LOWER('Exercise equipment');
UPDATE public.amenities SET code = 'OUTDOOR_SHOWER'      WHERE code IS NULL AND LOWER(name) = LOWER('Outdoor shower');
UPDATE public.amenities SET code = 'POOL_TABLE'          WHERE code IS NULL AND LOWER(name) = LOWER('Pool table');
UPDATE public.amenities SET code = 'INDOOR_FIREPLACE'    WHERE code IS NULL AND LOWER(name) = LOWER('Indoor fireplace');
UPDATE public.amenities SET code = 'PIANO'               WHERE code IS NULL AND LOWER(name) = LOWER('Piano');
UPDATE public.amenities SET code = 'LAKE_ACCESS'         WHERE code IS NULL AND LOWER(name) = LOWER('Lake access');
UPDATE public.amenities SET code = 'BEACH_ACCESS'        WHERE code IS NULL AND LOWER(name) = LOWER('Beach access');
UPDATE public.amenities SET code = 'SKI_IN_OUT'          WHERE code IS NULL AND LOWER(name) = LOWER('Ski-in/ski-out');
UPDATE public.amenities SET code = 'SMOKE_ALARM'         WHERE code IS NULL AND LOWER(name) = LOWER('Smoke alarm');
UPDATE public.amenities SET code = 'FIRST_AID_KIT'       WHERE code IS NULL AND LOWER(name) = LOWER('First aid kit');
UPDATE public.amenities SET code = 'FIRE_EXTINGUISHER'   WHERE code IS NULL AND LOWER(name) = LOWER('Fire extinguisher');
UPDATE public.amenities SET code = 'CO_ALARM'            WHERE code IS NULL AND LOWER(name) = LOWER('Carbon monoxide alarm');
UPDATE public.amenities SET code = 'BALCONY'             WHERE code IS NULL AND LOWER(name) = LOWER('Balcony');
UPDATE public.amenities SET code = 'ELEVATOR'            WHERE code IS NULL AND LOWER(name) = LOWER('Elevator');
UPDATE public.amenities SET code = 'GYM'                 WHERE code IS NULL AND LOWER(name) = LOWER('Gym');

-- Insert missing ML-aligned amenities if not already present
INSERT INTO public.amenities (amenity_id, code, name, category, created_at)
SELECT gen_random_uuid(), v.code, v.name, v.category, NOW()
FROM (VALUES
    ('BALCONY',  'Balcony',  'FACILITIES'),
    ('ELEVATOR', 'Elevator', 'FACILITIES'),
    ('GYM',      'Gym',      'FACILITIES')
) AS v(code, name, category)
WHERE NOT EXISTS (
    SELECT 1 FROM public.amenities a
    WHERE LOWER(a.name) = LOWER(v.name) OR UPPER(a.code) = UPPER(v.code)
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_amenities_code
    ON public.amenities (code)
    WHERE code IS NOT NULL;
