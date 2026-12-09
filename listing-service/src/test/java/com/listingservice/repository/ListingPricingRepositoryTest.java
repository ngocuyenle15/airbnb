package com.listingservice.repository;

import com.listingservice.constant.ListingStatus;
import com.listingservice.constant.PropertyType;
import com.listingservice.constant.RoomType;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPricing;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** B3: the startup alignment query really rewrites tampered guest service fees (H2, test profile). */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ListingPricingRepositoryTest {

    @Autowired
    private ListingPricingRepository pricingRepository;
    @Autowired
    private EntityManager entityManager;

    private int sequence;

    private UUID persistWithFee(BigDecimal fee) {
        Listing listing = Listing.builder()
                .hostId("host-1").title("Listing " + (++sequence)).description("desc")
                .propertyType(PropertyType.APARTMENT).roomType(RoomType.ENTIRE_PLACE)
                .numBedrooms(1).numBeds(1).numBathrooms(BigDecimal.ONE).maxGuests(2)
                .address("1 street").city("Ha Noi").country("Vietnam")
                .latitude(new BigDecimal("21.0285")).longitude(new BigDecimal("105.8542"))
                .status(ListingStatus.ACTIVE).instantBook(false)
                .build();
        listing.setCancellationPolicyCode("FLEXIBLE");
        ListingPricing pricing = ListingPricing.builder().listing(listing)
                .basePrice(new BigDecimal("100")).currency("VND").serviceFeePercentage(fee).build();
        listing.setPricing(pricing);
        entityManager.persist(listing);
        return listing.getListingId();
    }

    private BigDecimal feeOf(UUID listingId) {
        return pricingRepository.findByListingListingId(listingId).orElseThrow().getServiceFeePercentage();
    }

    @Test
    void alignsEveryDifferingRowAndIsIdempotent() {
        UUID zero = persistWithFee(BigDecimal.ZERO);
        UUID hundred = persistWithFee(new BigDecimal("100"));
        UUID already = persistWithFee(new BigDecimal("5"));
        entityManager.flush();
        entityManager.clear();

        int updated = pricingRepository.alignServiceFeePercentage(new BigDecimal("5"));
        entityManager.clear();

        assertThat(updated).isEqualTo(2);
        assertThat(feeOf(zero)).isEqualByComparingTo("5");
        assertThat(feeOf(hundred)).isEqualByComparingTo("5");
        assertThat(feeOf(already)).isEqualByComparingTo("5");
        assertThat(pricingRepository.alignServiceFeePercentage(new BigDecimal("5"))).isZero();
    }
}
