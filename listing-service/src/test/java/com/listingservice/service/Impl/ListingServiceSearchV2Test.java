package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.request.ListingFilterRequest;
import com.listingservice.dto.response.ListingResponse;
import com.listingservice.entity.Listing;
import com.listingservice.mapper.IListingMapper;
import com.listingservice.repository.ListingRepository;
import com.listingservice.search.ListingSearchCriteria;
import com.listingservice.service.AvailabilityClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListingServiceSearchV2Test {

    @Mock
    ListingRepository listingRepository;

    @Mock
    IListingMapper listingMapper;

    @Mock
    AvailabilityClient availabilityClient;

    @InjectMocks
    ListingService listingService;

    @Test
    void searchListingsUsesOnlyActiveListingsAndDoesNotUseLegacyStatusQueries() {
        Listing activeMatch = listing("Hanoi", "Hanoi", "Vietnam", 2);
        Listing activeOtherCity = listing("Dalat", "Dalat", "Vietnam", 2);
        when(listingRepository.searchActiveListings(ListingStatus.ACTIVE, "hanoi", "vietnam", 2))
            .thenReturn(List.of(activeMatch, activeOtherCity));
        when(listingMapper.toResponse(any())).thenAnswer(invocation -> response(invocation.getArgument(0)));

        List<ListingResponse> results = listingService.searchListings(
            "hanoi",
            "vietnam",
            2,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().getListingId()).isEqualTo(activeMatch.getListingId());
        verify(listingRepository).searchActiveListings(ListingStatus.ACTIVE, "hanoi", "vietnam", 2);
        verify(availabilityClient, never()).getAvailability(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
    }

    @Test
    void searchListingsFiltersUnavailableListingsWhenDateRangeIsProvided() {
        LocalDate checkIn = LocalDate.of(2026, 7, 10);
        LocalDate checkOut = LocalDate.of(2026, 7, 12);
        Listing available = listing("Hanoi", "Hanoi", "Vietnam", 2);
        Listing unavailable = listing("Hanoi", "Hanoi", "Vietnam", 2);
        when(listingRepository.searchActiveListings(ListingStatus.ACTIVE, "hanoi", null, 1))
            .thenReturn(List.of(available, unavailable));
        when(availabilityClient.getAvailability(
            List.of(available.getListingId(), unavailable.getListingId()),
            checkIn,
            checkOut)).thenReturn(Map.of(
            available.getListingId().toString(), true,
            unavailable.getListingId().toString(), false));
        when(listingMapper.toResponse(any())).thenAnswer(invocation -> response(invocation.getArgument(0)));

        List<ListingResponse> results = listingService.searchListings(
            "Hanoi",
            null,
            1,
            null,
            null,
            null,
            null,
            null,
            checkIn,
            checkOut);

        assertThat(results).extracting(ListingResponse::getListingId).containsExactly(available.getListingId());
        verify(availabilityClient).getAvailability(List.of(available.getListingId(), unavailable.getListingId()), checkIn, checkOut);
    }

    @Test
    void searchListingsWithFiltersUsesIdOnlySearchAndPreservesCandidateOrder() {
        Listing first = listing("Hanoi", "Hanoi", "Vietnam", 2);
        Listing second = listing("Hanoi", "Hanoi", "Vietnam", 4);
        ListingFilterRequest request = ListingFilterRequest.builder()
                .city("Hanoi")
                .limit(6)
                .build();

        List<UUID> candidateIds = List.of(second.getListingId(), first.getListingId());
        when(listingRepository.findCandidateIds(any(), eq(0), eq(6))).thenReturn(candidateIds);
        when(listingRepository.findByListingIdIn(candidateIds)).thenReturn(List.of(first, second));
        when(listingMapper.toResponse(any())).thenAnswer(invocation -> response(invocation.getArgument(0)));

        List<ListingResponse> results = listingService.searchListingsWithFilters(request);

        assertThat(results)
                .extracting(ListingResponse::getListingId)
                .containsExactly(second.getListingId(), first.getListingId());

        ArgumentCaptor<ListingSearchCriteria> criteriaCaptor = ArgumentCaptor.forClass(ListingSearchCriteria.class);
        verify(listingRepository).findCandidateIds(criteriaCaptor.capture(), eq(0), eq(6));
        assertThat(criteriaCaptor.getValue().city()).isEqualTo("hanoi");
        assertThat(criteriaCaptor.getValue().limit()).isEqualTo(6);
        verify(listingRepository).findByListingIdIn(candidateIds);
        verify(listingRepository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void searchListingsMatchesLocationWithoutAccentsOrSpaces() {
        Listing match = listing("Nha Trang", "Khánh Hòa", "Vietnam", 2);
        when(listingRepository.searchActiveListings(ListingStatus.ACTIVE, "khanhhoa", "Vietnam", null))
            .thenReturn(List.of(match));
        when(listingMapper.toResponse(any())).thenAnswer(invocation -> response(invocation.getArgument(0)));

        List<ListingResponse> results = listingService.searchListings(
            "Khanh Hoa",
            "Vietnam",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null);

        assertThat(results).hasSize(1);
        assertThat(results.getFirst().getListingId()).isEqualTo(match.getListingId());
        verify(listingRepository).searchActiveListings(ListingStatus.ACTIVE, "khanhhoa", "Vietnam", null);
    }

    @Test
    void searchWithFiltersPassesRadiusAndAmenitiesToTheQueryInsteadOfFilteringAfterTheLimit() {
        UUID wifi = UUID.randomUUID();
        ListingFilterRequest request = ListingFilterRequest.builder()
                .latitude(new BigDecimal("21.0285"))
                .longitude(new BigDecimal("105.8542"))
                .radiusKm(5.0)
                .amenityIds(List.of(wifi))
                .amenityNames(List.of("  Pool "))
                .limit(10)
                .build();
        when(listingRepository.findCandidateIds(any(), anyInt(), anyInt())).thenReturn(List.of());

        listingService.searchListingsWithFilters(request);

        ArgumentCaptor<ListingSearchCriteria> criteria = ArgumentCaptor.forClass(ListingSearchCriteria.class);
        verify(listingRepository).findCandidateIds(criteria.capture(), eq(0), eq(10));
        assertThat(criteria.getValue().hasRadiusFilter()).isTrue();
        assertThat(criteria.getValue().radiusKm()).isEqualTo(5.0);
        assertThat(criteria.getValue().amenityIds()).containsExactly(wifi);
        assertThat(criteria.getValue().amenityNames()).containsExactly("pool");
    }

    @Test
    void searchWithDatesPagesThroughCandidatesUntilTheLimitIsFilled() {
        LocalDate checkIn = LocalDate.now().plusDays(5);
        LocalDate checkOut = checkIn.plusDays(2);
        ListingFilterRequest request = ListingFilterRequest.builder()
                .checkIn(checkIn).checkOut(checkOut).limit(2).build();
        int window = 2 * ListingService.AVAILABILITY_WINDOW_FACTOR;

        List<Listing> firstWindow = listings(window);
        List<Listing> secondWindow = listings(window);
        stubWindow(0, window, firstWindow);
        stubWindow(window, window, secondWindow);
        // only the last listing of window 1 and the 3rd + 5th of window 2 are free
        Map<String, Boolean> availability = new java.util.HashMap<>();
        availability.put(firstWindow.get(window - 1).getListingId().toString(), true);
        availability.put(secondWindow.get(2).getListingId().toString(), true);
        availability.put(secondWindow.get(4).getListingId().toString(), true);
        when(availabilityClient.getAvailability(anyList(), eq(checkIn), eq(checkOut))).thenReturn(availability);
        when(listingMapper.toResponse(any())).thenAnswer(invocation -> response(invocation.getArgument(0)));

        List<ListingResponse> results = listingService.searchListingsWithFilters(request);

        assertThat(results).extracting(ListingResponse::getListingId).containsExactly(
                firstWindow.get(window - 1).getListingId(),
                secondWindow.get(2).getListingId());
        verify(listingRepository, never()).findCandidateIds(any(), eq(2 * window), anyInt());
    }

    @Test
    void searchWithDatesStopsAfterTheMaximumNumberOfWindows() {
        LocalDate checkIn = LocalDate.now().plusDays(5);
        LocalDate checkOut = checkIn.plusDays(2);
        ListingFilterRequest request = ListingFilterRequest.builder()
                .checkIn(checkIn).checkOut(checkOut).limit(1).build();
        int window = ListingService.AVAILABILITY_WINDOW_FACTOR;
        when(listingRepository.findCandidateIds(any(), anyInt(), eq(window))).thenAnswer(invocation ->
                listings(window).stream().map(Listing::getListingId).toList());
        when(listingRepository.findByListingIdIn(anyList())).thenAnswer(invocation -> {
            List<UUID> ids = invocation.getArgument(0);
            return ids.stream().map(id -> Listing.builder().listingId(id).status(ListingStatus.ACTIVE).build()).toList();
        });
        when(availabilityClient.getAvailability(anyList(), eq(checkIn), eq(checkOut))).thenReturn(Map.of());

        assertThat(listingService.searchListingsWithFilters(request)).isEmpty();
        verify(listingRepository, times(ListingService.MAX_AVAILABILITY_WINDOWS)).findCandidateIds(any(), anyInt(), eq(window));
    }

    private void stubWindow(int offset, int size, List<Listing> listings) {
        List<UUID> ids = listings.stream().map(Listing::getListingId).toList();
        when(listingRepository.findCandidateIds(any(), eq(offset), eq(size))).thenReturn(ids);
        when(listingRepository.findByListingIdIn(ids)).thenReturn(listings);
    }

    private List<Listing> listings(int count) {
        return java.util.stream.IntStream.range(0, count)
                .mapToObj(i -> listing("Hanoi", "Hanoi", "Vietnam", 2))
                .toList();
    }

    private Listing listing(String city, String state, String country, int maxGuests) {
        return Listing.builder()
                .listingId(UUID.randomUUID())
                .city(city)
                .state(state)
                .country(country)
                .maxGuests(maxGuests)
                .status(ListingStatus.ACTIVE)
                .build();
    }

    private ListingResponse response(Listing listing) {
        return ListingResponse.builder()
                .listingId(listing.getListingId())
                .city(listing.getCity())
                .country(listing.getCountry())
                .maxGuests(listing.getMaxGuests())
                .status(listing.getStatus())
                .build();
    }
}
