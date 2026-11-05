package com.activityservice.controller;

import com.activityservice.dto.RecentlyViewedResponse;
import com.activityservice.service.RecentlyViewedService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/activities")
public class RecentlyViewedController {

  private final RecentlyViewedService recentlyViewedService;

  public RecentlyViewedController(RecentlyViewedService recentlyViewedService) {
    this.recentlyViewedService = recentlyViewedService;
  }

  @GetMapping("/users/{keycloakUserId}/recently-viewed")
  public RecentlyViewedResponse getRecentlyViewed(
      @PathVariable String keycloakUserId,
      @RequestParam(defaultValue = "10") Integer limit,
      @AuthenticationPrincipal Jwt jwt) {
    requireCurrentUser(keycloakUserId, jwt);
    return new RecentlyViewedResponse(
        keycloakUserId,
        recentlyViewedService.getRecentlyViewed(keycloakUserId, limit));
  }

  private void requireCurrentUser(String keycloakUserId, Jwt jwt) {
    if (jwt == null || !keycloakUserId.equals(jwt.getSubject())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot read another user's activity history");
    }
  }
}
