package com.listingservice.service.Impl;

import com.listingservice.dto.request.HouseRulesRequest;
import com.listingservice.entity.HouseRules;
import com.listingservice.entity.Listing;
import com.listingservice.mapper.IHouseRulesMapper;
import com.listingservice.repository.HouseRulesRepository;
import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HouseRulesServiceTest {

    @Test
    void updatesListingTimesInTheSameRulesTransaction() {
        HouseRulesRepository rulesRepository = mock(HouseRulesRepository.class);
        ListingRepository listingRepository = mock(ListingRepository.class);
        IHouseRulesMapper mapper = mock(IHouseRulesMapper.class);
        HouseRulesService service = new HouseRulesService(rulesRepository, listingRepository, mapper);
        UUID listingId = UUID.randomUUID();
        Listing listing = Listing.builder().listingId(listingId).build();
        HouseRules rules = HouseRules.builder().listing(listing).build();
        HouseRulesRequest request = HouseRulesRequest.builder()
                .checkInFrom(LocalTime.of(14, 0))
                .checkInTo(LocalTime.of(22, 0))
                .checkOutTime(LocalTime.of(11, 0))
                .build();
        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(rulesRepository.findByListingListingId(listingId)).thenReturn(Optional.of(rules));
        when(rulesRepository.save(rules)).thenReturn(rules);

        service.createOrUpdateHouseRules(listingId, request);

        assertThat(listing.getCheckInStartTime()).isEqualTo(LocalTime.of(14, 0));
        assertThat(listing.getCheckInEndTime()).isEqualTo(LocalTime.of(22, 0));
        assertThat(listing.getCheckOutTime()).isEqualTo(LocalTime.of(11, 0));
        verify(listingRepository).save(listing);
    }
}
