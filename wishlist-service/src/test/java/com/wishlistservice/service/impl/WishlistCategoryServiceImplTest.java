package com.wishlistservice.service.impl;

import com.wishlistservice.dto.request.CreateWishlistCategoryRequest;
import com.wishlistservice.dto.request.UpdateWishlistCategoryRequest;
import com.wishlistservice.entity.WishlistCategory;
import com.wishlistservice.exception.AppException;
import com.wishlistservice.repository.WishlistCategoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WishlistCategoryServiceImplTest {

  @Test
  void checksDuplicateNamesAfterTrimmingWhitespace() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    CreateWishlistCategoryRequest request = new CreateWishlistCategoryRequest();
    request.setName("  Summer stays  ");
    when(repository.existsByUserIdAndNameIgnoreCase("user-1", "Summer stays")).thenReturn(true);

    assertThatThrownBy(() -> service.createCategory("user-1", request))
        .isInstanceOf(AppException.class);

    verify(repository).existsByUserIdAndNameIgnoreCase("user-1", "Summer stays");
  }

  @Test
  void refusesToRenameTheDefaultCollection() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    UUID categoryId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder()
        .categoryId(categoryId)
        .userId("user-1")
        .name("Saved")
        .isDefault(true)
        .build();
    UpdateWishlistCategoryRequest request = UpdateWishlistCategoryRequest.builder().name("Renamed").build();
    when(repository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));

    assertThatThrownBy(() -> service.updateCategory("user-1", categoryId, request))
        .isInstanceOf(AppException.class);

    verify(repository, never()).save(category);
  }

  @Test
  void refusesToDeleteTheDefaultCollection() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    UUID categoryId = UUID.randomUUID();
    WishlistCategory category = WishlistCategory.builder()
        .categoryId(categoryId)
        .userId("user-1")
        .name("Saved")
        .isDefault(true)
        .build();
    when(repository.findByCategoryIdAndUserId(categoryId, "user-1")).thenReturn(Optional.of(category));

    assertThatThrownBy(() -> service.deleteCategory("user-1", categoryId))
        .isInstanceOf(AppException.class);

    verify(repository, never()).delete(category);
  }

  @Test
  void loadsCollectionCountsWithoutInitializingItemCollections() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    WishlistCategory category = WishlistCategory.builder().name("Favorites").build();
    WishlistCategoryRepository.CategorySummary summary = mock(
        WishlistCategoryRepository.CategorySummary.class);
    when(summary.getCategory()).thenReturn(category);
    when(summary.getItemCount()).thenReturn(42L);
    when(repository.findSummariesByUserId("user-1")).thenReturn(java.util.List.of(summary));

    assertThat(service.getMyCategories("user-1"))
        .singleElement()
        .extracting("itemCount")
        .isEqualTo(42L);
  }

  @Test
  void refusesCollectionsBeyondThePerUserLimit() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    CreateWishlistCategoryRequest request = CreateWishlistCategoryRequest.builder().name("Overflow").build();
    when(repository.countByUserId("user-1")).thenReturn(50L);

    assertThatThrownBy(() -> service.createCategory("user-1", request))
        .isInstanceOf(AppException.class);

    verify(repository, never()).save(org.mockito.ArgumentMatchers.any());
  }

  @Test
  void convertsConcurrentDuplicateNameConstraintToBusinessError() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    CreateWishlistCategoryRequest request = CreateWishlistCategoryRequest.builder().name("Summer").build();
    when(repository.saveAndFlush(org.mockito.ArgumentMatchers.any()))
        .thenThrow(new DataIntegrityViolationException("uq_wishlist_category_user_name"));

    assertThatThrownBy(() -> service.createCategory("user-1", request))
        .isInstanceOf(AppException.class);
  }

  @Test
  void preservesUnrelatedDatabaseIntegrityFailures() {
    WishlistCategoryRepository repository = mock(WishlistCategoryRepository.class);
    WishlistCategoryServiceImpl service = new WishlistCategoryServiceImpl(repository);
    CreateWishlistCategoryRequest request = CreateWishlistCategoryRequest.builder().name("Summer").build();
    DataIntegrityViolationException failure = new DataIntegrityViolationException("different_constraint");
    when(repository.saveAndFlush(org.mockito.ArgumentMatchers.any())).thenThrow(failure);

    assertThatThrownBy(() -> service.createCategory("user-1", request))
        .isSameAs(failure);
  }
}
