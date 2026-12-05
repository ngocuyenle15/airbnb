package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.mapper.IListingPhotoMapper;
import com.listingservice.repository.ListingPhotoRepository;
import com.listingservice.repository.ListingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ListingStabilizationRegressionTest {

    @Mock private ListingPhotoRepository listingPhotoRepository;
    @Mock private ListingRepository listingRepository;
    @Mock private IListingPhotoMapper listingPhotoMapper;

    @Test
    void springBootKafkaAutoConfigurationIsOnClasspath() throws Exception {
        Class<?> autoConfig = Class.forName(
                "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration");
        assertThat(autoConfig).isNotNull();
    }

    @Test
    void setCoverPhotoFlushesOldCoverBeforePromotingNewCover() {
        UUID listingId = UUID.randomUUID();
        UUID oldCoverId = UUID.randomUUID();
        UUID newCoverId = UUID.randomUUID();
        Listing listing = Listing.builder().listingId(listingId).status(ListingStatus.ACTIVE).build();
        ListingPhoto oldCover = ListingPhoto.builder().photoId(oldCoverId).listing(listing).isCover(true).build();
        ListingPhoto newCover = ListingPhoto.builder().photoId(newCoverId).listing(listing).isCover(false).build();

        when(listingPhotoRepository.findById(newCoverId)).thenReturn(Optional.of(newCover));
        when(listingPhotoRepository.findByListingListingIdAndIsCoverTrue(listingId)).thenReturn(Optional.of(oldCover));

        ListingPhotoService service = new ListingPhotoService(listingPhotoRepository, listingRepository, listingPhotoMapper);
        service.setCoverPhoto(listingId, newCoverId);

        assertThat(oldCover.getIsCover()).isFalse();
        assertThat(newCover.getIsCover()).isTrue();

        InOrder order = inOrder(listingPhotoRepository);
        order.verify(listingPhotoRepository).saveAndFlush(oldCover);
        order.verify(listingPhotoRepository).saveAndFlush(newCover);
    }

    @Test
    void deleteCoverPhotoFlushesDeleteBeforePromotingNextPhoto() {
        UUID listingId = UUID.randomUUID();
        UUID coverId = UUID.randomUUID();
        UUID nextId = UUID.randomUUID();
        Listing listing = Listing.builder().listingId(listingId).status(ListingStatus.ACTIVE).build();
        ListingPhoto cover = ListingPhoto.builder().photoId(coverId).listing(listing).isCover(true).build();
        ListingPhoto next = ListingPhoto.builder().photoId(nextId).listing(listing).isCover(false).build();

        when(listingPhotoRepository.findById(coverId)).thenReturn(Optional.of(cover));
        when(listingPhotoRepository.countByListingListingId(listingId)).thenReturn(2L);
        when(listingPhotoRepository.findByListingListingIdOrderByDisplayOrderAsc(listingId)).thenReturn(List.of(next));

        ListingPhotoService service = new ListingPhotoService(listingPhotoRepository, listingRepository, listingPhotoMapper);
        service.deletePhoto(listingId, coverId);

        assertThat(next.getIsCover()).isTrue();

        InOrder order = inOrder(listingPhotoRepository);
        order.verify(listingPhotoRepository).deleteById(coverId);
        order.verify(listingPhotoRepository).flush();
        order.verify(listingPhotoRepository).save(next);
    }
}
