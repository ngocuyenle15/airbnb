package com.listingservice.repository;

import com.listingservice.search.ListingSearchCriteria;

import java.util.List;
import java.util.UUID;

public interface ListingSearchRepository {

    /** First page of matching ids, at most {@code criteria.limit()}. */
    default List<UUID> findCandidateIds(ListingSearchCriteria criteria) {
        return findCandidateIds(criteria, 0, criteria.limit());
    }

    /**
     * Ids of ACTIVE, non-deleted listings matching every SQL-evaluable filter of {@code criteria}
     * (text, location, capacity, price, types, instant book, radius, amenities), in the requested
     * sort order with a stable tie-breaker, so consecutive windows never overlap or skip rows.
     */
    List<UUID> findCandidateIds(ListingSearchCriteria criteria, int offset, int maxResults);
}
