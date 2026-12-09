package com.listingservice.repository;

import com.listingservice.entity.ListingPricing;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface ListingPricingRepository extends JpaRepository<ListingPricing, UUID> {
    
    // Tìm pricing theo listing
    Optional<ListingPricing> findByListingListingId(UUID listingId);
    
    // Xóa pricing theo listing
    void deleteByListingListingId(UUID listingId);
    
    // Kiểm tra listing đã có pricing chưa
    boolean existsByListingListingId(UUID listingId);

    /** B3: sets the platform guest service fee on every row that differs; returns rows changed. */
    @Modifying
    @Query("update ListingPricing p set p.serviceFeePercentage = :fee "
            + "where p.serviceFeePercentage is null or p.serviceFeePercentage <> :fee")
    int alignServiceFeePercentage(@Param("fee") BigDecimal fee);
}