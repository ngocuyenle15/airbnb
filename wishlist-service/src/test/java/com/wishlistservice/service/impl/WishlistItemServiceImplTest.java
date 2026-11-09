package com.wishlistservice.service.impl;

import com.wishlistservice.dto.request.MoveWishlistItemRequest;
import com.wishlistservice.dto.request.CreateWishlistItemRequest;
import com.wishlistservice.dto.response.WishlistItemResponse;
import com.wishlistservice.entity.WishlistCategory;
import com.wishlistservice.entity.WishlistItem;
import com.wishlistservice.repository.WishlistCategoryRepository;
import com.wishlistservice.repository.WishlistItemRepository;
import com.wishlistservice.service.ListingClient;
import com.wishlistservice.exception.AppException;
import com.wishlistservice.exception.ErrorCode;
import feign.FeignException;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WishlistItemServiceImplTest {

  @Test
  void movingToCurrentCollectionIsANoOp() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(
        itemRepository, categoryRepository, mock(ListingClient.class));
    UUID categoryId = UUID.randomUUID();
    UUID itemId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder().categoryId(categoryId).userId("user-1").build();
    WishlistItem item = WishlistItem.builder()
        .itemId(itemId)
        .category(category)
        .listingId(UUID.randomUUID())
        .build();
    MoveWishlistItemRequest request = new MoveWishlistItemRequest();
    request.setTargetCategoryId(categoryId);
    when(itemRepository.findByItemIdAndCategoryUserId(itemId, "user-1")).thenReturn(Optional.of(item));

    WishlistItemResponse response = service.moveItem("user-1", itemId, request);

    assertThat(response.getCategoryId()).isEqualTo(categoryId);
    verify(categoryRepository, never()).findByCategoryIdAndUserId(categoryId, "user-1");
    verify(itemRepository, never()).save(item);
  }

  @Test
  void rejectsListingsThatAreNotActive() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    ListingClient listingClient = mock(ListingClient.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(
        itemRepository, categoryRepository, listingClient);
    UUID categoryId = UUID.randomUUID();
    UUID listingId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder().categoryId(categoryId).userId("user-1").build();
    CreateWishlistItemRequest request = CreateWishlistItemRequest.builder().listingId(listingId).build();
    when(categoryRepository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));
    when(listingClient.getListing(listingId)).thenReturn(new ListingClient.ListingEnvelope(
        new ListingClient.ListingSummary(listingId, "DRAFT")));

    assertThatThrownBy(() -> service.addItem("user-1", categoryId, request))
        .isInstanceOf(AppException.class);

    verify(itemRepository, never()).save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void mapsMissingListingFromFeignToListingNotAvailable() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    ListingClient listingClient = mock(ListingClient.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(
        itemRepository, categoryRepository, listingClient);
    UUID categoryId = UUID.randomUUID();
    UUID listingId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder().categoryId(categoryId).userId("user-1").build();
    CreateWishlistItemRequest request = CreateWishlistItemRequest.builder().listingId(listingId).build();
    when(categoryRepository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));
    when(listingClient.getListing(listingId)).thenThrow(mock(FeignException.NotFound.class));

    assertThatThrownBy(() -> service.addItem("user-1", categoryId, request))
        .isInstanceOfSatisfying(AppException.class, exception ->
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.LISTING_NOT_AVAILABLE));

    verify(itemRepository, never()).save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void mapsListingServiceFailureToServiceUnavailable() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    ListingClient listingClient = mock(ListingClient.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(
        itemRepository, categoryRepository, listingClient);
    UUID categoryId = UUID.randomUUID();
    UUID listingId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder().categoryId(categoryId).userId("user-1").build();
    CreateWishlistItemRequest request = CreateWishlistItemRequest.builder().listingId(listingId).build();
    when(categoryRepository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));
    when(listingClient.getListing(listingId)).thenThrow(mock(FeignException.class));

    assertThatThrownBy(() -> service.addItem("user-1", categoryId, request))
        .isInstanceOfSatisfying(AppException.class, exception ->
            assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.LISTING_SERVICE_UNAVAILABLE));

    verify(itemRepository, never()).save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void refusesItemsBeyondTheCollectionLimit() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    ListingClient listingClient = mock(ListingClient.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(
        itemRepository, categoryRepository, listingClient);
    UUID categoryId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder().categoryId(categoryId).userId("user-1").build();
    when(categoryRepository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));
    when(itemRepository.countByCategoryCategoryId(categoryId)).thenReturn(200L);

    assertThatThrownBy(() -> service.addItem(
        "user-1", categoryId, CreateWishlistItemRequest.builder().listingId(UUID.randomUUID()).build()))
        .isInstanceOf(AppException.class);

    verify(listingClient, never()).getListing(org.mockito.ArgumentMatchers.any());
  }
}
