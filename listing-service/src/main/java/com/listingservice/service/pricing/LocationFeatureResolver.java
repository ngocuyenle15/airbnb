package com.listingservice.service.pricing;

import org.springframework.stereotype.Component;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Resolves listing address/city/state (and coordinates fallback) into one of the 6
 * HCMC {@code search_area} categories trained into the XGBoost pricing model.
 */
@Component
public class LocationFeatureResolver {

    public static final String DISTRICT_1 = "District-1--Ho-Chi-Minh-City--Vietnam";
    public static final String DISTRICT_2 = "District-2--Ho-Chi-Minh-City--Vietnam";
    public static final String DISTRICT_3 = "District-3--Ho-Chi-Minh-City--Vietnam";
    public static final String BINH_THANH = "Binh-Thanh-District--Ho-Chi-Minh-City--Vietnam";
    public static final String PHU_NHUAN = "Phu-Nhuan-District--Ho-Chi-Minh-City--Vietnam";
    public static final String DEFAULT_HCMC = "Ho-Chi-Minh-City--Vietnam";

    private static final Pattern DISTRICT_1_PATTERN = Pattern.compile("\\b(quan\\s*1|q\\.?\\s*1|district\\s*1|d\\.?\\s*1)\\b");
    private static final Pattern DISTRICT_2_PATTERN = Pattern.compile("\\b(quan\\s*2|q\\.?\\s*2|district\\s*2|d\\.?\\s*2|thao\\s*dien|thu\\s*thiem|an\\s*phu)\\b");
    private static final Pattern DISTRICT_3_PATTERN = Pattern.compile("\\b(quan\\s*3|q\\.?\\s*3|district\\s*3|d\\.?\\s*3)\\b");
    private static final Pattern BINH_THANH_PATTERN = Pattern.compile("\\b(binh\\s*thanh)\\b");
    private static final Pattern PHU_NHUAN_PATTERN = Pattern.compile("\\b(phu\\s*nhuan)\\b");

    private record DistrictAnchor(String searchArea, double lat, double lon, double maxRadiusKm) {}

    private static final DistrictAnchor[] ANCHORS = new DistrictAnchor[] {
            new DistrictAnchor(DISTRICT_1, 10.7769, 106.7009, 1.8),
            new DistrictAnchor(DISTRICT_3, 10.7844, 106.6844, 1.5),
            new DistrictAnchor(PHU_NHUAN, 10.7992, 106.6803, 1.5),
            new DistrictAnchor(BINH_THANH, 10.8038, 106.7091, 2.2),
            new DistrictAnchor(DISTRICT_2, 10.7872, 106.7498, 3.0)
    };

    public String resolveSearchArea(String address, String city, String state, double latitude, double longitude) {
        String combined = normalize(joinNonBlank(address, state, city));

        if (DISTRICT_1_PATTERN.matcher(combined).find()) {
            return DISTRICT_1;
        }
        if (DISTRICT_3_PATTERN.matcher(combined).find()) {
            return DISTRICT_3;
        }
        if (BINH_THANH_PATTERN.matcher(combined).find()) {
            return BINH_THANH;
        }
        if (PHU_NHUAN_PATTERN.matcher(combined).find()) {
            return PHU_NHUAN;
        }
        if (DISTRICT_2_PATTERN.matcher(combined).find()) {
            return DISTRICT_2;
        }

        // Coordinate fallback to nearest trained district anchor if within its core radius
        String nearestArea = DEFAULT_HCMC;
        double bestDist = Double.MAX_VALUE;
        for (DistrictAnchor anchor : ANCHORS) {
            double dist = haversineKm(latitude, longitude, anchor.lat(), anchor.lon());
            if (dist <= anchor.maxRadiusKm() && dist < bestDist) {
                bestDist = dist;
                nearestArea = anchor.searchArea();
            }
        }
        return nearestArea;
    }

    public static double haversineKm(double lat1, double lon1, double lat2, double lon2) {
        double earthRadiusKm = 6371.0;
        double p1 = Math.toRadians(lat1);
        double p2 = Math.toRadians(lat2);
        double dp = Math.toRadians(lat2 - lat1);
        double dl = Math.toRadians(lon2 - lon1);
        double a = Math.pow(Math.sin(dp / 2.0), 2)
                + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(dl / 2.0), 2);
        return 2.0 * earthRadiusKm * Math.asin(Math.sqrt(a));
    }

    private String joinNonBlank(String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part != null && !part.isBlank()) {
                if (!sb.isEmpty()) {
                    sb.append(' ');
                }
                sb.append(part);
            }
        }
        return sb.toString();
    }

    private String normalize(String value) {
        if (value == null || value.isBlank()) {
            return "";
        }
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}+", "")
                .replace('đ', 'd')
                .replace('Đ', 'D')
                .toLowerCase(Locale.ROOT)
                .replaceAll("[,.;/\\-_]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }
}
