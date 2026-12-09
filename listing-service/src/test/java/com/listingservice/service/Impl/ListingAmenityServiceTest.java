package com.listingservice.service.Impl;

import com.listingservice.entity.Amenity;
import com.listingservice.entity.Listing;
import com.listingservice.mapper.IAmenityMapper;
import com.listingservice.repository.AmenityRepository;
import com.listingservice.repository.ListingAmenityRepository;
import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListingAmenityServiceTest {

    @Mock
    private ListingAmenityRepository listingAmenityRepository;

    @Mock
    private ListingRepository listingRepository;

    @Mock
    private AmenityRepository amenityRepository;

    @Mock
    private IAmenityMapper amenityMapper;

    @InjectMocks
    private ListingAmenityService listingAmenityService;

    @Test
    void updateListingAmenities_replacesAnExistingAmenityWithoutDuplicateCheck() {
        UUID listingId = UUID.randomUUID();
        UUID amenityId = UUID.randomUUID();
        Listing listing = new Listing();
        Amenity amenity = new Amenity();
        amenity.setAmenityId(amenityId);
        var existingLink = com.listingservice.entity.ListingAmenity.builder()
                .listing(listing)
                .amenity(amenity)
                .build();
        listing.getListingAmenities().add(existingLink);

        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));
        when(amenityRepository.findById(amenityId)).thenReturn(Optional.of(amenity));

        listingAmenityService.updateListingAmenities(listingId, List.of(amenityId));

        assertEquals(1, listing.getListingAmenities().size());
        verify(listingRepository).save(listing);
    }

    @Test
    void updateListingAmenityNames_clearsCollectionWhenEmptyListPassed() {
        UUID listingId = UUID.randomUUID();
        Listing listing = new Listing();
        Amenity amenity = new Amenity();
        amenity.setAmenityId(UUID.randomUUID());
        listing.getListingAmenities().add(com.listingservice.entity.ListingAmenity.builder()
                .listing(listing)
                .amenity(amenity)
                .build());

        when(listingRepository.findById(listingId)).thenReturn(Optional.of(listing));

        listingAmenityService.updateListingAmenityNames(listingId, List.of());

        assertTrue(listing.getListingAmenities().isEmpty());
        verify(listingRepository).save(listing);
    }
}
