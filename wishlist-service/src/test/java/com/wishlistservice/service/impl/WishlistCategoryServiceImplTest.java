package com.wishlistservice.service.impl;

import com.wishlistservice.dto.request.CreateWishlistCategoryRequest;
import com.wishlistservice.exception.AppException;
import com.wishlistservice.repository.WishlistCategoryRepository;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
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
}
