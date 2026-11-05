package com.wishlistservice.service.impl;

import com.wishlistservice.dto.request.MoveWishlistItemRequest;
import com.wishlistservice.dto.response.WishlistItemResponse;
import com.wishlistservice.entity.WishlistCategory;
import com.wishlistservice.entity.WishlistItem;
import com.wishlistservice.repository.WishlistCategoryRepository;
import com.wishlistservice.repository.WishlistItemRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WishlistItemServiceImplTest {

  @Test
  void movingToCurrentCollectionIsANoOp() {
    WishlistItemRepository itemRepository = mock(WishlistItemRepository.class);
    WishlistCategoryRepository categoryRepository = mock(WishlistCategoryRepository.class);
    WishlistItemServiceImpl service = new WishlistItemServiceImpl(itemRepository, categoryRepository);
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
}
