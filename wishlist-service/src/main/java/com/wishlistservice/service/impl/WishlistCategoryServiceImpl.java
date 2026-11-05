package com.wishlistservice.service.impl;

import com.wishlistservice.exception.AppException;
import com.wishlistservice.exception.ErrorCode;
import com.wishlistservice.dto.request.CreateWishlistCategoryRequest;
import com.wishlistservice.dto.request.UpdateWishlistCategoryRequest;
import com.wishlistservice.dto.response.WishlistCategoryResponse;
import com.wishlistservice.entity.WishlistCategory;
import com.wishlistservice.repository.WishlistCategoryRepository;
import com.wishlistservice.service.IWishlistCategoryService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class WishlistCategoryServiceImpl implements IWishlistCategoryService {
  private static final int MAX_COLLECTIONS_PER_USER = 50;
  private static final String USER_NAME_CONSTRAINT = "uq_wishlist_category_user_name";
  private final WishlistCategoryRepository categoryRepository;

  @Override
  public WishlistCategoryResponse createCategory(String userId, CreateWishlistCategoryRequest request) {
    if (categoryRepository.countByUserId(userId) >= MAX_COLLECTIONS_PER_USER) {
      throw new AppException(ErrorCode.COLLECTION_LIMIT_REACHED);
    }
    String normalizedName = request.getName().trim();
    if (categoryRepository.existsByUserIdAndNameIgnoreCase(userId, normalizedName)) {
      throw new AppException(ErrorCode.DUPLICATE_COLLECTION_NAME);
    }

    WishlistCategory category = WishlistCategory.builder()
        .userId(userId)
        .name(normalizedName)
        .description(request.getDescription())
        .build();

    category = saveCategory(category);
    return toResponse(category, 0L);
  }

  @Override
  @Transactional(readOnly = true)
  public List<WishlistCategoryResponse> getMyCategories(String userId) {
    return categoryRepository.findSummariesByUserId(userId)
        .stream()
        .map(summary -> toResponse(summary.getCategory(), summary.getItemCount()))
        .toList();
  }

  @Override
  @Transactional(readOnly = true)
  public WishlistCategoryResponse getCategoryById(String userId, UUID categoryId) {
    var summary = categoryRepository.findSummaryByCategoryIdAndUserId(categoryId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
    return toResponse(summary.getCategory(), summary.getItemCount());
  }

  @Override
  public WishlistCategoryResponse updateCategory(String userId, UUID categoryId, UpdateWishlistCategoryRequest request) {
    WishlistCategory category = categoryRepository.findByCategoryIdAndUserId(categoryId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
    if (Boolean.TRUE.equals(category.getIsDefault())) {
      throw new AppException(ErrorCode.DEFAULT_COLLECTION_IMMUTABLE);
    }

    String normalizedName = request.getName().trim();
    if (!category.getName().equalsIgnoreCase(normalizedName)
        && categoryRepository.existsByUserIdAndNameIgnoreCase(userId, normalizedName)) {
      throw new AppException(ErrorCode.DUPLICATE_COLLECTION_NAME);
    }

    category.setName(normalizedName);
    category.setDescription(request.getDescription());

    category = saveCategory(category);
    return toResponse(category, (long) category.getItems().size());
  }

  @Override
  public void deleteCategory(String userId, UUID categoryId) {
    WishlistCategory category = categoryRepository.findByCategoryIdAndUserId(categoryId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
    if (Boolean.TRUE.equals(category.getIsDefault())) {
      throw new AppException(ErrorCode.DEFAULT_COLLECTION_IMMUTABLE);
    }
    categoryRepository.delete(category);
  }

  private WishlistCategoryResponse toResponse(WishlistCategory category, Long itemCount) {
    return WishlistCategoryResponse.builder()
        .categoryId(category.getCategoryId())
        .name(category.getName())
        .description(category.getDescription())
        .isDefault(category.getIsDefault())
        .itemCount(itemCount)
        .createdAt(category.getCreatedAt())
        .build();
  }

  private WishlistCategory saveCategory(WishlistCategory category) {
    try {
      return categoryRepository.saveAndFlush(category);
    } catch (DataIntegrityViolationException exception) {
      if (isCollectionNameConstraint(exception)) {
        throw new AppException(ErrorCode.DUPLICATE_COLLECTION_NAME);
      }
      throw exception;
    }
  }

  private boolean isCollectionNameConstraint(Throwable exception) {
    Throwable current = exception;
    while (current != null) {
      if (current instanceof org.hibernate.exception.ConstraintViolationException constraintException
          && USER_NAME_CONSTRAINT.equalsIgnoreCase(constraintException.getConstraintName())) {
        return true;
      }
      if (current.getMessage() != null
          && current.getMessage().toLowerCase(java.util.Locale.ROOT).contains(USER_NAME_CONSTRAINT)) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }
}
