package com.listingservice.service.pricing;

import com.listingservice.dto.request.ListingPricingRequest;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPricing;
import com.listingservice.mapper.IListingPricingMapper;
import com.listingservice.repository.ListingPricingRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.Impl.ListingPricingService;
import org.junit.jupiter.api.Test;
import org.mapstruct.factory.Mappers;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** B3: hosts must not be able to set the platform's guest service fee. */
class GuestServiceFeeTest {

    private final ListingPricingRepository pricingRepository = mock(ListingPricingRepository.class);
    private final ListingRepository listingRepository = mock(ListingRepository.class);
    private final IListingPricingMapper mapper = Mappers.getMapper(IListingPricingMapper.class);
    private final GuestServiceFeePolicy policy = new GuestServiceFeePolicy(new BigDecimal("5"));
    private final ListingPricingService service =
            new ListingPricingService(pricingRepository, listingRepository, mapper, policy);

    private final UUID listingId = UUID.randomUUID();

    private ListingPricing saveAndCapture(ListingPricingRequest request, ListingPricing existing) {
        Listing listing = Listing.builder().listingId(listingId).build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(pricingRepository.findByListingListingId(listingId)).thenReturn(Optional.ofNullable(existing));
        when(pricingRepository.save(any(ListingPricing.class))).thenAnswer(i -> i.getArgument(0));

        service.createOrUpdatePricing(listingId, request);

        ArgumentCaptor<ListingPricing> saved = ArgumentCaptor.forClass(ListingPricing.class);
        verify(pricingRepository).save(saved.capture());
        return saved.getValue();
    }

    @Test
    void hostSuppliedServiceFeeIsIgnoredOnTheWire() {
        // Same leniency as the app's Jackson 3 setup: an unknown property is dropped, not rejected.
        JsonMapper json = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
        ListingPricingRequest request = json.readValue(
                "{\"basePrice\":100,\"currency\":\"VND\",\"serviceFeePercentage\":0}", ListingPricingRequest.class);

        ListingPricing saved = saveAndCapture(request, null);

        assertThat(saved.getServiceFeePercentage()).isEqualByComparingTo("5");
        assertThat(saved.getBasePrice()).isEqualByComparingTo("100");
    }

    @Test
    void existingTamperedFeeIsOverwrittenOnSave() {
        ListingPricing tampered = ListingPricing.builder()
                .basePrice(new BigDecimal("100")).currency("VND").serviceFeePercentage(new BigDecimal("100")).build();
        ListingPricingRequest request = ListingPricingRequest.builder()
                .basePrice(new BigDecimal("120")).currency("VND").build();

        ListingPricing saved = saveAndCapture(request, tampered);

        assertThat(saved.getServiceFeePercentage()).isEqualByComparingTo("5");
        assertThat(saved.getBasePrice()).isEqualByComparingTo("120");
    }

    @Test
    void startupAlignmentAppliesThePolicyValue() {
        GuestServiceFeeAlignment alignment = new GuestServiceFeeAlignment(pricingRepository, policy);
        alignment.run(null);
        verify(pricingRepository).alignServiceFeePercentage(new BigDecimal("5"));
    }

    @Test
    void policyRejectsOutOfRangeValues() {
        assertThatThrownBy(() -> new GuestServiceFeePolicy(new BigDecimal("-1")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new GuestServiceFeePolicy(new BigDecimal("100.01")))
                .isInstanceOf(IllegalStateException.class);
        assertThat(new GuestServiceFeePolicy(BigDecimal.ZERO).percentage()).isEqualByComparingTo("0");
    }
}
