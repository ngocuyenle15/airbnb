package com.ratingservice.controller;

import com.ratingservice.service.RatingService;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RatingControllerTest {

  @Test
  void normalizesHostReviewPaginationAndSort() {
    RatingService ratingService = mock(RatingService.class);
    RatingController controller = new RatingController(ratingService);
    when(ratingService.getReviewsByHost(eq("host-1"), org.mockito.ArgumentMatchers.any()))
        .thenReturn(Page.empty());

    controller.getReviewsByHost("host-1", -5, 1000, "unknownColumn", "sideways");

    var pageable = org.mockito.ArgumentCaptor.forClass(Pageable.class);
    verify(ratingService).getReviewsByHost(eq("host-1"), pageable.capture());
    assertThat(pageable.getValue().getPageNumber()).isZero();
    assertThat(pageable.getValue().getPageSize()).isEqualTo(100);
    assertThat(pageable.getValue().getSort().getOrderFor("createdAt")).isNotNull();
  }
}
