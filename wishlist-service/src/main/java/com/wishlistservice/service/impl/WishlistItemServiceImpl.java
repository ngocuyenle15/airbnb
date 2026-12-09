package com.wishlistservice.service.impl;

import com.wishlistservice.exception.AppException;
import com.wishlistservice.exception.ErrorCode;
import com.wishlistservice.dto.request.CreateWishlistItemRequest;
import com.wishlistservice.dto.request.MoveWishlistItemRequest;
import com.wishlistservice.dto.request.UpdateWishlistItemRequest;
import com.wishlistservice.dto.response.WishlistItemResponse;
import com.wishlistservice.entity.WishlistCategory;
import com.wishlistservice.entity.WishlistItem;
import com.wishlistservice.repository.WishlistCategoryRepository;
import com.wishlistservice.repository.WishlistItemRepository;
import com.wishlistservice.service.IWishlistItemService;
import com.wishlistservice.service.ListingClient;
import feign.FeignException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.UUID;

@Service
public class WishlistItemServiceImpl implements IWishlistItemService {
  private static final int MAX_ITEMS_PER_COLLECTION = 200;

  private final WishlistItemRepository itemRepository;
  private final WishlistCategoryRepository categoryRepository;
  private final ListingClient listingClient;
  private final TransactionTemplate transactionTemplate;

  public WishlistItemServiceImpl(
      WishlistItemRepository itemRepository,
      WishlistCategoryRepository categoryRepository,
      ListingClient listingClient
  ) {
    this(itemRepository, categoryRepository, listingClient, null);
  }

  @Autowired
  public WishlistItemServiceImpl(
      WishlistItemRepository itemRepository,
      WishlistCategoryRepository categoryRepository,
      ListingClient listingClient,
      TransactionTemplate transactionTemplate
  ) {
    this.itemRepository = itemRepository;
    this.categoryRepository = categoryRepository;
    this.listingClient = listingClient;
    this.transactionTemplate = transactionTemplate;
  }

  @Override
  public WishlistItemResponse addItem(String userId, UUID categoryId, CreateWishlistItemRequest request) {
    // Fast pre-check before remote HTTP so invalid/full collections never call listing-service,
    // while keeping the HTTP call outside any long-lived DB transaction.
    categoryRepository.findByCategoryIdAndUserId(categoryId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
    if (itemRepository.countByCategoryCategoryId(categoryId) >= MAX_ITEMS_PER_COLLECTION) {
      throw new AppException(ErrorCode.COLLECTION_ITEM_LIMIT_REACHED);
    }

    ListingClient.ListingEnvelope listing = fetchListing(request.getListingId());
    if (listing == null || listing.data() == null || !"ACTIVE".equals(listing.data().status())) {
      throw new AppException(ErrorCode.LISTING_NOT_AVAILABLE);
    }

    java.util.function.Supplier<WishlistItemResponse> writeTx = () -> {
      WishlistCategory category = categoryRepository.findByCategoryIdAndUserId(categoryId, userId)
          .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

      if (itemRepository.countByCategoryCategoryId(categoryId) >= MAX_ITEMS_PER_COLLECTION) {
        throw new AppException(ErrorCode.COLLECTION_ITEM_LIMIT_REACHED);
      }

      if (itemRepository.existsByCategoryCategoryIdAndListingId(categoryId, request.getListingId())) {
        throw new AppException(ErrorCode.ITEM_ALREADY_EXISTS_IN_COLLECTION);
      }

      WishlistItem item = WishlistItem.builder()
          .category(category)
          .listingId(request.getListingId())
          .note(request.getNote())
          .build();

      item = saveItem(item);
      return toResponse(item);
    };

    return transactionTemplate != null
        ? transactionTemplate.execute(status -> writeTx.get())
        : writeTx.get();
  }

  @Override
  @Transactional(readOnly = true)
  public List<WishlistItemResponse> getItemsByCategory(String userId, UUID categoryId) {
    categoryRepository.findByCategoryIdAndUserId(categoryId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    return itemRepository.findByCategoryCategoryIdOrderByCreatedAtDesc(categoryId)
        .stream()
        .map(this::toResponse)
        .toList();
  }

  @Override
  @Transactional(readOnly = true)
  public WishlistItemResponse getItem(String userId, UUID itemId) {
    WishlistItem item = itemRepository.findByItemIdAndCategoryUserId(itemId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.ITEM_NOT_FOUND));
    return toResponse(item);
  }

  @Override
  @Transactional
  public WishlistItemResponse updateItem(String userId, UUID itemId, UpdateWishlistItemRequest request) {
    WishlistItem item = itemRepository.findByItemIdAndCategoryUserId(itemId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.ITEM_NOT_FOUND));

    item.setNote(request.getNote());
    item = itemRepository.save(item);
    return toResponse(item);
  }

  @Override
  @Transactional
  public WishlistItemResponse moveItem(String userId, UUID itemId, MoveWishlistItemRequest request) {
    WishlistItem item = itemRepository.findByItemIdAndCategoryUserId(itemId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.ITEM_NOT_FOUND));

    if (item.getCategory().getCategoryId().equals(request.getTargetCategoryId())) {
      return toResponse(item);
    }

    WishlistCategory target = categoryRepository.findByCategoryIdAndUserId(request.getTargetCategoryId(), userId)
        .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));

    if (itemRepository.countByCategoryCategoryId(target.getCategoryId()) >= MAX_ITEMS_PER_COLLECTION) {
      throw new AppException(ErrorCode.COLLECTION_ITEM_LIMIT_REACHED);
    }

    if (itemRepository.existsByCategoryCategoryIdAndListingId(target.getCategoryId(), item.getListingId())) {
      throw new AppException(ErrorCode.ITEM_ALREADY_EXISTS_IN_COLLECTION);
    }

    item.setCategory(target);
    item = saveItem(item);
    return toResponse(item);
  }

  private WishlistItem saveItem(WishlistItem item) {
    try {
      return itemRepository.saveAndFlush(item);
    } catch (DataIntegrityViolationException ex) {
      throw new AppException(ErrorCode.ITEM_ALREADY_EXISTS_IN_COLLECTION);
    }
  }

  @Override
  @Transactional
  public void deleteItem(String userId, UUID itemId) {
    WishlistItem item = itemRepository.findByItemIdAndCategoryUserId(itemId, userId)
        .orElseThrow(() -> new AppException(ErrorCode.ITEM_NOT_FOUND));
    itemRepository.delete(item);
  }

  private WishlistItemResponse toResponse(WishlistItem item) {
    return WishlistItemResponse.builder()
        .itemId(item.getItemId())
        .categoryId(item.getCategory().getCategoryId())
        .listingId(item.getListingId())
        .note(item.getNote())
        .createdAt(item.getCreatedAt())
        .build();
  }

  private ListingClient.ListingEnvelope fetchListing(UUID listingId) {
    try {
      return listingClient.getListing(listingId);
    } catch (FeignException.NotFound exception) {
      throw new AppException(ErrorCode.LISTING_NOT_AVAILABLE);
    } catch (FeignException exception) {
      throw new AppException(ErrorCode.LISTING_SERVICE_UNAVAILABLE);
    }
  }
}
