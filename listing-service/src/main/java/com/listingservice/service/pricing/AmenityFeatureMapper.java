package com.listingservice.service.pricing;

import com.listingservice.entity.Amenity;
import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Collection;
import java.util.Locale;

/**
 * Maps system Amenities (preferring canonical {@code code}, falling back to normalized name)
 * to the exact 10 binary amenity flags expected by the v2 XGBoost pricing model.
 */
@Component
public class AmenityFeatureMapper {

    public record AmenityFlags(
            boolean hasKitchen,
            boolean hasPool,
            boolean hasParking,
            boolean hasWasher,
            boolean hasTv,
            boolean hasWorkspace,
            boolean hasElevator,
            boolean hasGym,
            boolean hasBalcony,
            boolean hasBbq
    ) {
        public int coreCount() {
            return (hasKitchen ? 1 : 0)
                    + (hasPool ? 1 : 0)
                    + (hasParking ? 1 : 0)
                    + (hasWasher ? 1 : 0)
                    + (hasTv ? 1 : 0)
                    + (hasWorkspace ? 1 : 0)
                    + (hasElevator ? 1 : 0)
                    + (hasGym ? 1 : 0)
                    + (hasBalcony ? 1 : 0)
                    + (hasBbq ? 1 : 0);
        }
    }

    public AmenityFlags fromAmenities(Collection<Amenity> amenities) {
        boolean kitchen = false;
        boolean pool = false;
        boolean parking = false;
        boolean washer = false;
        boolean tv = false;
        boolean workspace = false;
        boolean elevator = false;
        boolean gym = false;
        boolean balcony = false;
        boolean bbq = false;

        if (amenities != null) {
            for (Amenity amenity : amenities) {
                if (amenity == null) {
                    continue;
                }
                String code = amenity.getCode() != null ? amenity.getCode().trim().toUpperCase(Locale.ROOT) : "";
                String name = normalize(amenity.getName());

                if (isKitchen(code, name)) kitchen = true;
                if (isPool(code, name)) pool = true;
                if (isParking(code, name)) parking = true;
                if (isWasher(code, name)) washer = true;
                if (isTv(code, name)) tv = true;
                if (isWorkspace(code, name)) workspace = true;
                if (isElevator(code, name)) elevator = true;
                if (isGym(code, name)) gym = true;
                if (isBalcony(code, name)) balcony = true;
                if (isBbq(code, name)) bbq = true;
            }
        }

        return new AmenityFlags(
                kitchen, pool, parking, washer, tv,
                workspace, elevator, gym, balcony, bbq
        );
    }

    public AmenityFlags fromNames(Collection<String> names) {
        boolean kitchen = false;
        boolean pool = false;
        boolean parking = false;
        boolean washer = false;
        boolean tv = false;
        boolean workspace = false;
        boolean elevator = false;
        boolean gym = false;
        boolean balcony = false;
        boolean bbq = false;

        if (names != null) {
            for (String rawName : names) {
                if (rawName == null || rawName.isBlank()) {
                    continue;
                }
                String code = rawName.trim().toUpperCase(Locale.ROOT);
                String name = normalize(rawName);

                if (isKitchen(code, name)) kitchen = true;
                if (isPool(code, name)) pool = true;
                if (isParking(code, name)) parking = true;
                if (isWasher(code, name)) washer = true;
                if (isTv(code, name)) tv = true;
                if (isWorkspace(code, name)) workspace = true;
                if (isElevator(code, name)) elevator = true;
                if (isGym(code, name)) gym = true;
                if (isBalcony(code, name)) balcony = true;
                if (isBbq(code, name)) bbq = true;
            }
        }

        return new AmenityFlags(
                kitchen, pool, parking, washer, tv,
                workspace, elevator, gym, balcony, bbq
        );
    }

    private boolean isKitchen(String code, String name) {
        return "KITCHEN".equals(code) || name.contains("kitchen") || name.contains("bep");
    }

    private boolean isPool(String code, String name) {
        if ("POOL_TABLE".equals(code) || name.contains("pool table") || name.contains("bi da")) {
            return false;
        }
        return "POOL".equals(code) || name.equals("pool") || name.contains("swimming pool")
                || name.contains("be boi") || name.contains("ho boi");
    }

    private boolean isParking(String code, String name) {
        return "PARKING_FREE".equals(code) || "PARKING_PAID".equals(code)
                || name.contains("parking") || name.contains("do xe") || name.contains("dau xe");
    }

    private boolean isWasher(String code, String name) {
        return "WASHER".equals(code) || name.contains("washer") || name.contains("washing")
                || name.contains("may giat");
    }

    private boolean isTv(String code, String name) {
        return "TV".equals(code) || name.equals("tv") || name.contains("television")
                || name.contains("smart tv") || name.contains("tivi");
    }

    private boolean isWorkspace(String code, String name) {
        return "WORKSPACE".equals(code) || name.contains("workspace") || name.contains("work space")
                || name.contains("lam viec");
    }

    private boolean isElevator(String code, String name) {
        return "ELEVATOR".equals(code) || name.contains("elevator") || name.contains("lift")
                || name.contains("thang may");
    }

    private boolean isGym(String code, String name) {
        return "GYM".equals(code) || "EXERCISE_EQUIPMENT".equals(code)
                || name.contains("gym") || name.contains("fitness")
                || name.contains("exercise") || name.contains("tap the duc");
    }

    private boolean isBalcony(String code, String name) {
        return "BALCONY".equals(code) || name.contains("balcony") || name.contains("ban cong");
    }

    private boolean isBbq(String code, String name) {
        return "BBQ_GRILL".equals(code) || name.contains("bbq") || name.contains("barbecue")
                || name.contains("lo nuong");
    }

    private String normalize(String value) {
        if (value == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD);
        String stripped = decomposed.replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[-_]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
        return stripped;
    }
}
