package com.wishlistservice.repository;

import com.wishlistservice.entity.WishlistCategory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface WishlistCategoryRepository extends JpaRepository<WishlistCategory, UUID> {
  interface CategorySummary {
    WishlistCategory getCategory();
    long getItemCount();
  }

  Optional<WishlistCategory> findByCategoryIdAndUserId(UUID categoryId, String userId);
  boolean existsByUserIdAndNameIgnoreCase(String userId, String name);
  long countByUserId(String userId);

  @Query("""
      select c as category, count(i) as itemCount
      from WishlistCategory c
      left join c.items i
      where c.userId = :userId
      group by c
      order by c.createdAt desc
      """)
  List<CategorySummary> findSummariesByUserId(@Param("userId") String userId);

  @Query("""
      select c as category, count(i) as itemCount
      from WishlistCategory c
      left join c.items i
      where c.categoryId = :categoryId and c.userId = :userId
      group by c
      """)
  Optional<CategorySummary> findSummaryByCategoryIdAndUserId(
      @Param("categoryId") UUID categoryId,
      @Param("userId") String userId);
}
