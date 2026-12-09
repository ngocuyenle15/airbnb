package com.listingservice.service.Impl;

import com.listingservice.dto.request.ListingPhotoRequest;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.mapper.IListingPhotoMapper;
import com.listingservice.repository.ListingPhotoRepository;
import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Review finding S5: @CanManageListing only authorizes {listingId}; the photo must belong to it.
 * Host A owns LISTING_A and must not be able to touch PHOTO_OF_B via /listings/LISTING_A/photos/PHOTO_OF_B.
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListingPhotoServiceOwnershipTest {

    private static final UUID LISTING_A = UUID.randomUUID();
    private static final UUID LISTING_B = UUID.randomUUID();

    @Mock
    private ListingPhotoRepository listingPhotoRepository;
    @Mock
    private ListingRepository listingRepository;
    @Mock
    private IListingPhotoMapper listingPhotoMapper;
    @InjectMocks
    private ListingPhotoService service;

    private ListingPhoto photoOfB;
    private ListingPhoto coverOfA;

    @BeforeEach
    void setUp() {
        photoOfB = ListingPhoto.builder()
                .photoId(UUID.randomUUID())
                .listing(Listing.builder().listingId(LISTING_B).build())
                .isCover(true)
                .build();
        coverOfA = ListingPhoto.builder()
                .photoId(UUID.randomUUID())
                .listing(Listing.builder().listingId(LISTING_A).build())
                .isCover(true)
                .build();
        when(listingPhotoRepository.findById(photoOfB.getPhotoId())).thenReturn(Optional.of(photoOfB));
        when(listingPhotoRepository.findById(coverOfA.getPhotoId())).thenReturn(Optional.of(coverOfA));
        when(listingPhotoRepository.findByListingListingIdAndIsCoverTrue(LISTING_A)).thenReturn(Optional.of(coverOfA));
        when(listingRepository.existsById(any())).thenReturn(true);
    }

    private static void assertNotBelongs(Runnable call) {
        assertThatThrownBy(call::run)
                .isInstanceOf(AppException.class)
                .extracting("errorCode")
                .isEqualTo(ErrorCode.PHOTO_NOT_BELONGS_TO_LISTING);
    }

    @Test
    void deleteRejectsPhotoOfAnotherListing() {
        assertNotBelongs(() -> service.deletePhoto(LISTING_A, photoOfB.getPhotoId()));
        verify(listingPhotoRepository, never()).deleteById(any());
        verify(listingPhotoRepository, never()).delete(any());
    }

    @Test
    void updateRejectsPhotoOfAnotherListing() {
        assertNotBelongs(() -> service.updatePhoto(LISTING_A, photoOfB.getPhotoId(), new ListingPhotoRequest()));
        verify(listingPhotoMapper, never()).updateEntity(any(), any());
        verify(listingPhotoRepository, never()).save(any());
    }

    @Test
    void getRejectsPhotoOfAnotherListing() {
        assertNotBelongs(() -> service.getPhotoById(LISTING_A, photoOfB.getPhotoId()));
    }

    @Test
    void nullListingIdIsRejected() {
        assertNotBelongs(() -> service.deletePhoto(null, photoOfB.getPhotoId()));
    }

    @Test
    void setCoverRejectsForeignPhotoWithoutTouchingCurrentCover() {
        assertNotBelongs(() -> service.setCoverPhoto(LISTING_A, photoOfB.getPhotoId()));
        verify(listingPhotoRepository, never()).save(any());
        verify(listingPhotoRepository, never()).findByListingListingIdAndIsCoverTrue(any());
    }

    @Test
    void reorderRejectsForeignPhoto() {
        assertNotBelongs(() -> service.reorderPhotos(LISTING_A, List.of(photoOfB.getPhotoId())));
        verify(listingPhotoRepository, never()).save(any());
    }

    @Test
    void ownerCanDeleteOwnPhoto() {
        service.deletePhoto(LISTING_A, coverOfA.getPhotoId());
        verify(listingPhotoRepository).deleteById(coverOfA.getPhotoId());
    }

    @Test
    void reorderPhotos_prioritizesGivenIdsAndShiftsRemainingPhotosAfter() {
        Listing listingA = Listing.builder().listingId(LISTING_A).build();
        ListingPhoto photo2 = ListingPhoto.builder()
                .photoId(UUID.randomUUID())
                .listing(listingA)
                .displayOrder(2)
                .build();
        ListingPhoto photo3 = ListingPhoto.builder()
                .photoId(UUID.randomUUID())
                .listing(listingA)
                .displayOrder(3)
                .build();
        coverOfA.setDisplayOrder(1);

        when(listingPhotoRepository.findById(photo2.getPhotoId())).thenReturn(Optional.of(photo2));
        when(listingPhotoRepository.findByListingListingIdOrderByDisplayOrderAsc(LISTING_A))
                .thenReturn(List.of(coverOfA, photo2, photo3));

        service.reorderPhotos(LISTING_A, List.of(photo2.getPhotoId()));

        org.junit.jupiter.api.Assertions.assertEquals(1, photo2.getDisplayOrder());
        org.junit.jupiter.api.Assertions.assertEquals(2, coverOfA.getDisplayOrder());
        org.junit.jupiter.api.Assertions.assertEquals(3, photo3.getDisplayOrder());
        verify(listingPhotoRepository).saveAll(List.of(photo2, coverOfA, photo3));
    }
}
