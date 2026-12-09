package com.listingservice.service.Impl;

import com.listingservice.constant.ListingStatus;
import com.listingservice.dto.request.ListingPhotoRequest;
import com.listingservice.dto.response.ListingPhotoResponse;
import com.listingservice.entity.Listing;
import com.listingservice.entity.ListingPhoto;
import com.listingservice.exception.AppException;
import com.listingservice.exception.ErrorCode;
import com.listingservice.mapper.IListingPhotoMapper;
import com.listingservice.repository.ListingPhotoRepository;
import com.listingservice.repository.ListingRepository;
import com.listingservice.service.IListingPhotoService;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
@Slf4j
public class ListingPhotoService implements IListingPhotoService {
    static final int MAX_PHOTOS_PER_LISTING = 30;

    ListingPhotoRepository listingPhotoRepository;
    ListingRepository listingRepository;
    IListingPhotoMapper listingPhotoMapper;
    
    @Override
    @Transactional
    public ListingPhotoResponse addPhoto(UUID listingId, ListingPhotoRequest request) {
        log.info("Adding photo to listing: {}", listingId);
        
        Listing listing = listingRepository.findById(listingId)
                .orElseThrow(() -> new AppException(ErrorCode.LISTING_NOT_FOUND));
        
        List<ListingPhoto> existingPhotos = listingPhotoRepository.findByListingListingIdOrderByDisplayOrderAsc(listingId);
        if (existingPhotos.size() >= MAX_PHOTOS_PER_LISTING) {
            throw new AppException(ErrorCode.MAX_PHOTOS_EXCEEDED);
        }
        int nextDisplayOrder = existingPhotos.stream()
                .map(ListingPhoto::getDisplayOrder)
                .filter(java.util.Objects::nonNull)
                .mapToInt(Integer::intValue)
                .max()
                .orElse(0) + 1;
        
        ListingPhoto photo = listingPhotoMapper.toEntity(request);
        photo.setListing(listing);
        photo.setDisplayOrder(nextDisplayOrder);
        
        // Set as cover if it's the first photo
        if (existingPhotos.isEmpty()) {
            photo.setIsCover(true);
        } else if (Boolean.TRUE.equals(photo.getIsCover())) {
            existingPhotos.stream()
                    .filter(existing -> Boolean.TRUE.equals(existing.getIsCover()))
                    .forEach(existing -> {
                        existing.setIsCover(false);
                        listingPhotoRepository.save(existing);
                    });
            listingPhotoRepository.flush();
        }
        
        ListingPhoto savedPhoto = listingPhotoRepository.save(photo);
        log.info("Photo added to listing: {}", listingId);
        
        return listingPhotoMapper.toResponse(savedPhoto);
    }
    
    @Override
    @Transactional
    public ListingPhotoResponse updatePhoto(UUID listingId, UUID photoId, ListingPhotoRequest request) {
        log.info("Updating photo: {} of listing: {}", photoId, listingId);
        
        ListingPhoto photo = findPhotoOfListing(listingId, photoId);
        
        listingPhotoMapper.updateEntity(photo, request);
        
        ListingPhoto updatedPhoto = listingPhotoRepository.save(photo);
        log.info("Photo updated: {}", photoId);
        
        return listingPhotoMapper.toResponse(updatedPhoto);
    }
    
    @Override
    @Transactional
    public void deletePhoto(UUID listingId, UUID photoId) {
        log.info("Deleting photo: {} of listing: {}", photoId, listingId);
        
        ListingPhoto photo = findPhotoOfListing(listingId, photoId);
        if (photo.getListing() != null
                && photo.getListing().getStatus() == ListingStatus.ACTIVE
                && listingPhotoRepository.countByListingListingId(listingId) <= 1) {
            throw new AppException(ErrorCode.CANNOT_DELETE_REQUIRED_ACTIVE_LISTING_DATA);
        }
        
        boolean wasCover = Boolean.TRUE.equals(photo.getIsCover());
        
        listingPhotoRepository.deleteById(photoId);
        // Flush DELETE before promoting a replacement cover photo so uq_listing_cover_photo is never violated.
        if (wasCover) {
            listingPhotoRepository.flush();
            List<ListingPhoto> remainingPhotos = listingPhotoRepository
                    .findByListingListingIdOrderByDisplayOrderAsc(listingId);
            
            if (!remainingPhotos.isEmpty()) {
                ListingPhoto newCover = remainingPhotos.get(0);
                newCover.setIsCover(true);
                listingPhotoRepository.save(newCover);
            }
        }
        
        log.info("Photo deleted: {}", photoId);
    }
    
    @Override
    public ListingPhotoResponse getPhotoById(UUID listingId, UUID photoId) {
        log.info("Getting photo by ID: {} of listing: {}", photoId, listingId);
        
        ListingPhoto photo = findPhotoOfListing(listingId, photoId);
        
        return listingPhotoMapper.toResponse(photo);
    }
    
    @Override
    public List<ListingPhotoResponse> getPhotosByListing(UUID listingId) {
        log.info("Getting photos for listing: {}", listingId);
        
        if (!listingRepository.existsById(listingId)) {
            throw new AppException(ErrorCode.LISTING_NOT_FOUND);
        }
        
        return listingPhotoRepository.findByListingListingIdOrderByDisplayOrderAsc(listingId)
                .stream()
                .map(listingPhotoMapper::toResponse)
                .toList();
    }
    
    @Override
    @Transactional
    public void setCoverPhoto(UUID listingId, UUID photoId) {
        log.info("Setting cover photo for listing: {}", listingId);
        
        // Ownership is verified BEFORE the current cover is touched.
        ListingPhoto newCover = findPhotoOfListing(listingId, photoId);
        if (Boolean.TRUE.equals(newCover.getIsCover())) {
            log.info("Photo {} is already the cover photo for listing: {}", photoId, listingId);
            return;
        }
        
        // Remove current cover and flush immediately before promoting newCover so uq_listing_cover_photo
        // (partial unique index WHERE is_cover = true) is never violated by Hibernate flush ordering.
        listingPhotoRepository.findByListingListingIdAndIsCoverTrue(listingId)
                .ifPresent(currentCover -> {
                    currentCover.setIsCover(false);
                    listingPhotoRepository.saveAndFlush(currentCover);
                });
        
        // Set new cover
        newCover.setIsCover(true);
        listingPhotoRepository.saveAndFlush(newCover);
        
        log.info("Cover photo set for listing: {}", listingId);
    }
    
    @Override
    @Transactional
    public void reorderPhotos(UUID listingId, List<UUID> photoIds) {
        log.info("Reordering photos for listing: {}", listingId);

        if (!listingRepository.existsById(listingId)) {
            throw new AppException(ErrorCode.LISTING_NOT_FOUND);
        }
        if (photoIds == null || photoIds.isEmpty()) {
            return;
        }

        // Verify ownership first and deduplicate while preserving client-requested order.
        Map<UUID, ListingPhoto> prioritizedById = new LinkedHashMap<>();
        for (UUID photoId : photoIds) {
            if (photoId == null || prioritizedById.containsKey(photoId)) {
                continue;
            }
            prioritizedById.put(photoId, findPhotoOfListing(listingId, photoId));
        }

        List<ListingPhoto> allPhotos = listingPhotoRepository
                .findByListingListingIdOrderByDisplayOrderAsc(listingId);

        List<ListingPhoto> reordered = new ArrayList<>(prioritizedById.values());
        for (ListingPhoto existing : allPhotos) {
            if (!prioritizedById.containsKey(existing.getPhotoId())) {
                reordered.add(existing);
            }
        }

        for (int i = 0; i < reordered.size(); i++) {
            reordered.get(i).setDisplayOrder(i + 1);
        }
        listingPhotoRepository.saveAll(reordered);

        log.info("Photos reordered for listing: {}", listingId);
    }

    /**
     * Loads a photo and verifies it belongs to the listing from the URL.
     * {@code @CanManageListing} only authorizes the listingId path variable, so every
     * photoId-based operation MUST go through this check (review finding S5).
     */
    private ListingPhoto findPhotoOfListing(UUID listingId, UUID photoId) {
        ListingPhoto photo = listingPhotoRepository.findById(photoId)
                .orElseThrow(() -> new AppException(ErrorCode.PHOTO_NOT_FOUND));
        if (listingId == null || photo.getListing() == null
                || !listingId.equals(photo.getListing().getListingId())) {
            throw new AppException(ErrorCode.PHOTO_NOT_BELONGS_TO_LISTING);
        }
        return photo;
    }
}