package com.activityservice.controller;

import com.activityservice.dto.RecommendationResponse;
import com.activityservice.service.CollaborativeFilteringService;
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
@RequestMapping("/recommendations")
public class RecommendationController {

  private final CollaborativeFilteringService collaborativeFilteringService;

  public RecommendationController(CollaborativeFilteringService collaborativeFilteringService) {
    this.collaborativeFilteringService = collaborativeFilteringService;
  }

  @GetMapping("/users/{keycloakUserId}")
  public RecommendationResponse recommendForUser(
      @PathVariable String keycloakUserId,
      @RequestParam(defaultValue = "10") Integer limit,
      @AuthenticationPrincipal Jwt jwt) {
    requireCurrentUser(keycloakUserId, jwt);
    return new RecommendationResponse(
        keycloakUserId,
        collaborativeFilteringService.recommend(keycloakUserId, limit));
  }

  private void requireCurrentUser(String keycloakUserId, Jwt jwt) {
    if (jwt == null || !keycloakUserId.equals(jwt.getSubject())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot read another user's recommendations");
    }
  }
}

