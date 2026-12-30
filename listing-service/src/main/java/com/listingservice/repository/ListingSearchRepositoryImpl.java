package com.listingservice.repository;

import com.listingservice.search.VietnameseTextFolding;
import com.listingservice.constant.ListingStatus;
import com.listingservice.entity.Amenity;
import com.listingservice.entity.AvailabilityCalendar;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingAmenity;
import com.listingservice.search.ListingSearchCriteria;
import com.listingservice.search.ListingSearchSort;
import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Subquery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Order;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import lombok.RequiredArgsConstructor;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@RequiredArgsConstructor
class ListingSearchRepositoryImpl implements ListingSearchRepository {
    private static final BigDecimal PRICE_ASC_NULL_SENTINEL = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final BigDecimal PRICE_DESC_NULL_SENTINEL = BigDecimal.ZERO;
    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final double COORDINATE_ROUNDING_ERROR_DEGREES = 0.0051;
    private static final double DEGREES_TO_RADIANS = Math.PI / 180.0;

    private static final String NON_WORD_CHARACTERS = "[^a-z0-9]+";

    private final EntityManager entityManager;

    @Override
    public List<UUID> findCandidateIds(ListingSearchCriteria criteria, int offset, int maxResults) {
        CriteriaBuilder criteriaBuilder = entityManager.getCriteriaBuilder();
        CriteriaQuery<UUID> query = criteriaBuilder.createQuery(UUID.class);
        Root<Listing> listing = query.from(Listing.class);
        Join<Listing, Object> pricing = null;

        List<Predicate> predicates = new ArrayList<>();
        predicates.add(criteriaBuilder.equal(listing.get("status"), ListingStatus.ACTIVE));

        addTextSearchPredicate(predicates, criteriaBuilder, listing, criteria.keyword());
        addCompactEqualsPredicate(predicates, criteriaBuilder, listing.get("city"), criteria.city());
        addCompactEqualsPredicate(predicates, criteriaBuilder, listing.get("state"), criteria.state());
        addCompactEqualsPredicate(predicates, criteriaBuilder, listing.get("country"), criteria.country());

        if (criteria.guests() != null) {
            predicates.add(criteriaBuilder.greaterThanOrEqualTo(listing.get("maxGuests"), criteria.guests()));
        }

        if (criteria.minBedrooms() != null) {
            predicates.add(criteriaBuilder.greaterThanOrEqualTo(listing.get("numBedrooms"), criteria.minBedrooms()));
        }

        if (criteria.minBeds() != null) {
            predicates.add(criteriaBuilder.greaterThanOrEqualTo(listing.get("numBeds"), criteria.minBeds()));
        }

        if (criteria.minBathrooms() != null) {
            predicates.add(criteriaBuilder.greaterThanOrEqualTo(listing.get("numBathrooms"), criteria.minBathrooms()));
        }

        if (!criteria.propertyTypes().isEmpty()) {
            predicates.add(listing.get("propertyType").in(criteria.propertyTypes()));
        }

        if (!criteria.roomTypes().isEmpty()) {
            predicates.add(listing.get("roomType").in(criteria.roomTypes()));
        }

        if (criteria.instantBook() != null) {
            predicates.add(criteriaBuilder.equal(listing.get("instantBook"), criteria.instantBook()));
        }

        if (criteria.petsAllowed() != null) {
            Join<Listing, Object> houseRules = listing.join("houseRules", JoinType.INNER);
            predicates.add(criteriaBuilder.equal(houseRules.get("petsAllowed"), criteria.petsAllowed()));
        }

        if (criteria.cancellationPolicyCode() != null) {
            predicates.add(criteriaBuilder.equal(
                    criteriaBuilder.upper(listing.get("cancellationPolicyCode")),
                    criteria.cancellationPolicyCode().toUpperCase(Locale.ROOT)
            ));
        }

        if (criteria.checkIn() != null && criteria.checkOut() != null && criteria.checkOut().isAfter(criteria.checkIn())) {
            int nights = (int) ChronoUnit.DAYS.between(criteria.checkIn(), criteria.checkOut());
            Subquery<Integer> blockedSubquery = query.subquery(Integer.class);
            Root<AvailabilityCalendar> cal = blockedSubquery.from(AvailabilityCalendar.class);
            blockedSubquery.select(criteriaBuilder.literal(1)).where(
                    criteriaBuilder.equal(cal.get("listing"), listing),
                    // LIST-07: same min/max nights rule as /availability/bookable.
                    criteriaBuilder.or(
                            criteriaBuilder.isFalse(cal.get("isAvailable")),
                            criteriaBuilder.greaterThan(cal.get("minNights"), nights),
                            criteriaBuilder.lessThan(cal.get("maxNights"), nights)
                    ),
                    criteriaBuilder.greaterThanOrEqualTo(cal.get("date"), criteria.checkIn()),
                    criteriaBuilder.lessThan(cal.get("date"), criteria.checkOut())
            );
            predicates.add(criteriaBuilder.not(criteriaBuilder.exists(blockedSubquery)));
        }

        if (criteria.hasPriceFilter()) {
            pricing = listing.join("pricing", JoinType.INNER);

            if (criteria.minPrice() != null) {
                predicates.add(criteriaBuilder.greaterThanOrEqualTo(pricing.get("basePrice"), criteria.minPrice()));
            }

            if (criteria.maxPrice() != null) {
                predicates.add(criteriaBuilder.lessThanOrEqualTo(pricing.get("basePrice"), criteria.maxPrice()));
            }
        }

        if (criteria.sortsByPrice() && pricing == null) {
            pricing = listing.join("pricing", JoinType.LEFT);
        }

        // B7: radius and amenities used to be filtered in memory AFTER the SQL limit, so a narrow
        // radius could return nothing although many listings matched. They are part of the query now.
        if (criteria.hasRadiusFilter()) {
            addRadiusPredicates(predicates, criteriaBuilder, listing, criteria);
        }
        addAmenityPredicates(predicates, criteriaBuilder, query, listing, criteria);

        List<Order> order = new ArrayList<>(orderBy(criteriaBuilder, listing, pricing, criteria.sort()));
        // Stable tie-breaker: windows fetched with different offsets must not overlap or skip rows.
        order.add(criteriaBuilder.asc(listing.get("listingId")));

        query.select(listing.get("listingId"))
                .where(criteriaBuilder.and(predicates.toArray(Predicate[]::new)))
                .orderBy(order);

        TypedQuery<UUID> typedQuery = entityManager.createQuery(query);
        typedQuery.setFirstResult(Math.max(offset, 0));
        typedQuery.setMaxResults(Math.max(maxResults, 1));
        return typedQuery.getResultList();
    }

    /**
     * Great-circle filter evaluated in SQL (no PostGIS). Uses the haversine term
     * {@code a = sin²(Δφ/2) + cos φ1 · cos φ2 · sin²(Δλ/2)} and the equivalence
     * {@code 2R·asin(√a) <= r  ⇔  a <= sin²(r / 2R)}, so only sin/cos are needed and there is
     * no acos/asin domain error from rounding. A latitude bounding box is added so an index on
     * latitude (if any) can prune rows before the trigonometry runs.
     * LIST-06: the distance uses the 2-decimal coordinates that are shown publicly, so repeated
     * searches cannot reveal the exact position. The bounding box is widened by the rounding error.
     */
    private void addRadiusPredicates(
            List<Predicate> predicates,
            CriteriaBuilder cb,
            Root<Listing> listing,
            ListingSearchCriteria criteria
    ) {
        double radiusKm = Math.min(criteria.radiusKm(), Math.PI * EARTH_RADIUS_KM);
        double centerLatitude = criteria.latitude();
        double centerLongitude = criteria.longitude();

        double latitudeDeltaDegrees = Math.toDegrees(radiusKm / EARTH_RADIUS_KM) * 1.001
                + COORDINATE_ROUNDING_ERROR_DEGREES;
        predicates.add(cb.between(
                listing.get("latitude"),
                BigDecimal.valueOf(centerLatitude - latitudeDeltaDegrees),
                BigDecimal.valueOf(centerLatitude + latitudeDeltaDegrees)
        ));

        Expression<Double> latitudeRadians = cb.prod(publicCoordinate(cb, listing.get("latitude")), DEGREES_TO_RADIANS);
        Expression<Double> longitudeRadians = cb.prod(publicCoordinate(cb, listing.get("longitude")), DEGREES_TO_RADIANS);
        double centerLatitudeRadians = Math.toRadians(centerLatitude);
        double centerLongitudeRadians = Math.toRadians(centerLongitude);

        Expression<Double> halfLatitudeDelta = cb.prod(cb.diff(latitudeRadians, centerLatitudeRadians), 0.5);
        Expression<Double> halfLongitudeDelta = cb.prod(cb.diff(longitudeRadians, centerLongitudeRadians), 0.5);
        Expression<Double> sinHalfLatitude = sin(cb, halfLatitudeDelta);
        Expression<Double> sinHalfLongitude = sin(cb, halfLongitudeDelta);

        Expression<Double> haversine = cb.sum(
                cb.prod(sinHalfLatitude, sinHalfLatitude),
                cb.prod(
                        cb.prod(cos(cb, latitudeRadians), Math.cos(centerLatitudeRadians)),
                        cb.prod(sinHalfLongitude, sinHalfLongitude)
                )
        );

        double maxHaversine = Math.pow(Math.sin(radiusKm / (2 * EARTH_RADIUS_KM)), 2);
        predicates.add(cb.lessThanOrEqualTo(haversine, maxHaversine));
    }

    private Expression<Double> publicCoordinate(CriteriaBuilder cb, Path<BigDecimal> coordinate) {
        return cb.round(coordinate, 2).as(Double.class);
    }

    /** "Contains all" semantics: one EXISTS per required amenity id / name. */
    private void addAmenityPredicates(
            List<Predicate> predicates,
            CriteriaBuilder cb,
            CriteriaQuery<UUID> query,
            Root<Listing> listing,
            ListingSearchCriteria criteria
    ) {
        for (UUID amenityId : criteria.amenityIds()) {
            Subquery<Integer> subquery = query.subquery(Integer.class);
            Root<ListingAmenity> listingAmenity = subquery.from(ListingAmenity.class);
            subquery.select(cb.literal(1)).where(
                    cb.equal(listingAmenity.get("listing"), listing),
                    cb.equal(listingAmenity.get("amenity").get("amenityId"), amenityId)
            );
            predicates.add(cb.exists(subquery));
        }

        for (String amenityName : criteria.amenityNames()) {
            String normalizedAmenity = amenityName == null ? "" : amenityName.replace("-", "").replace(" ", "");
            Subquery<Integer> subquery = query.subquery(Integer.class);
            Root<ListingAmenity> listingAmenity = subquery.from(ListingAmenity.class);
            Join<ListingAmenity, Amenity> amenity = listingAmenity.join("amenity");
            Expression<String> normalizedColumn = cb.function(
                    "replace",
                    String.class,
                    cb.function("replace", String.class, cb.lower(cb.trim(amenity.get("name"))), cb.literal("-"), cb.literal("")),
                    cb.literal(" "),
                    cb.literal("")
            );
            subquery.select(cb.literal(1)).where(
                    cb.equal(listingAmenity.get("listing"), listing),
                    cb.equal(normalizedColumn, normalizedAmenity)
            );
            predicates.add(cb.exists(subquery));
        }
    }

    private Expression<Double> sin(CriteriaBuilder cb, Expression<Double> value) {
        return cb.function("sin", Double.class, value);
    }

    private Expression<Double> cos(CriteriaBuilder cb, Expression<Double> value) {
        return cb.function("cos", Double.class, value);
    }

    /**
     * City, state and country match regardless of accents and spaces ("danang" finds "Đà Nẵng").
     * Free text (title, description) keeps its word boundaries, otherwise "hue" would match
     * "thuê" and "hanoi" would match "nhà nội thất". The address is hidden from the public response,
     * so it is not searchable.
     */
    private void addTextSearchPredicate(
            List<Predicate> predicates,
            CriteriaBuilder criteriaBuilder,
            Root<Listing> listing,
            String keyword
    ) {
        if (keyword == null) {
            return;
        }

        String pattern = "%" + compactText(keyword) + "%";
        List<Predicate> matches = new ArrayList<>(List.of(
            containsIgnoreCase(criteriaBuilder, listing.get("city"), pattern),
            containsIgnoreCase(criteriaBuilder, listing.get("state"), pattern),
            containsIgnoreCase(criteriaBuilder, listing.get("country"), pattern)
        ));

        String folded = foldText(keyword);
        if (folded.codePoints().anyMatch(cp -> cp > 127 && Character.isLetterOrDigit(cp))) {
            // Scripts without spaces between words (e.g. Japanese) have no usable word boundary.
            matches.add(containsIgnoreCase(criteriaBuilder, listing.get("title"), pattern));
            matches.add(containsIgnoreCase(criteriaBuilder, listing.get("description"), pattern));
        } else {
            String words = folded.replaceAll(NON_WORD_CHARACTERS, " ").trim();
            if (!words.isEmpty()) {
                matches.add(containsWords(criteriaBuilder, listing.get("title"), words));
                matches.add(containsWords(criteriaBuilder, listing.get("description"), words));
            }
        }
        predicates.add(criteriaBuilder.or(matches.toArray(Predicate[]::new)));
    }

    /**
     * Compares " word word " with " text with single spaces ". regexp_replace with the 'g' flag is
     * the PostgreSQL signature; H2 accepts the same call in PostgreSQL mode (used by the tests).
     */
    private Predicate containsWords(CriteriaBuilder criteriaBuilder, Path<String> path, String words) {
        Expression<String> singleSpaced = criteriaBuilder.function(
                "regexp_replace",
                String.class,
                foldedExpression(criteriaBuilder, path),
                criteriaBuilder.literal(NON_WORD_CHARACTERS),
                criteriaBuilder.literal(" "),
                criteriaBuilder.literal("g")
        );
        return criteriaBuilder.like(
                criteriaBuilder.concat(criteriaBuilder.concat(" ", singleSpaced), " "),
                "% " + words + " %"
        );
    }

    private Predicate containsIgnoreCase(CriteriaBuilder criteriaBuilder, Path<String> path, String pattern) {
        return criteriaBuilder.like(compactExpression(criteriaBuilder, path), pattern);
    }

    private void addCompactEqualsPredicate(
            List<Predicate> predicates,
            CriteriaBuilder criteriaBuilder,
            Path<String> path,
            String value
    ) {
        if (value != null) {
            predicates.add(criteriaBuilder.equal(
                    compactExpression(criteriaBuilder, path),
                    compactText(value)
            ));
        }
    }

    private Expression<String> compactExpression(CriteriaBuilder criteriaBuilder, Path<String> path) {
        return criteriaBuilder.function(
                "replace",
                String.class,
                foldedExpression(criteriaBuilder, path),
                criteriaBuilder.literal(" "),
                criteriaBuilder.literal("")
        );
    }

    private Expression<String> foldedExpression(CriteriaBuilder criteriaBuilder, Path<String> path) {
        return criteriaBuilder.function(
                "translate",
                String.class,
                criteriaBuilder.lower(path),
                criteriaBuilder.literal(VietnameseTextFolding.ACCENTED),
                criteriaBuilder.literal(VietnameseTextFolding.PLAIN)
        );
    }

    private String compactText(String value) {
        if (value == null) {
            return null;
        }

        return foldText(value).replaceAll("\\s+", "");
    }

    private String foldText(String value) {
        return Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
            .replaceAll("\\p{M}+", "")
            .replace('\u0111', 'd')
            .replace('\u0110', 'D');
    }

    private List<Order> orderBy(
            CriteriaBuilder criteriaBuilder,
            Root<Listing> listing,
            Join<Listing, Object> pricing,
            ListingSearchSort sort
    ) {
        return switch (sort) {
            case PRICE_ASC -> List.of(criteriaBuilder.asc(priceOr(criteriaBuilder, pricing, PRICE_ASC_NULL_SENTINEL)));
            case PRICE_DESC -> List.of(criteriaBuilder.desc(priceOr(criteriaBuilder, pricing, PRICE_DESC_NULL_SENTINEL)));
            case CREATED_ASC -> List.of(criteriaBuilder.asc(listing.get("createdAt")));
            case CREATED_DESC -> List.of(criteriaBuilder.desc(listing.get("createdAt")));
            case GUESTS_DESC -> List.of(
                    criteriaBuilder.desc(listing.get("maxGuests")),
                    criteriaBuilder.desc(listing.get("createdAt"))
            );
            case RELEVANCE -> List.of(
                    criteriaBuilder.asc(instantBookRank(criteriaBuilder, listing)),
                    criteriaBuilder.desc(listing.get("createdAt"))
            );
        };
    }

    private Expression<BigDecimal> priceOr(
            CriteriaBuilder criteriaBuilder,
            Join<Listing, Object> pricing,
            BigDecimal fallback
    ) {
        CriteriaBuilder.Coalesce<BigDecimal> coalesce = criteriaBuilder.coalesce();
        coalesce.value(pricing.get("basePrice"));
        coalesce.value(fallback);
        return coalesce;
    }

    private Expression<Integer> instantBookRank(CriteriaBuilder criteriaBuilder, Root<Listing> listing) {
        return criteriaBuilder.<Integer>selectCase()
                .when(criteriaBuilder.isTrue(listing.get("instantBook")), 0)
                .otherwise(1);
    }
}
