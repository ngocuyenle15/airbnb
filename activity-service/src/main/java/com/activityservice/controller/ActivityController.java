package com.activityservice.controller;

import com.activityservice.dto.ActivityBatchRequest;
import com.activityservice.dto.ActivityRequest;
import com.activityservice.service.ActivityIngestionService;
import jakarta.validation.Valid;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/activities")
public class ActivityController {

  private final ActivityIngestionService activityIngestionService;

  public ActivityController(ActivityIngestionService activityIngestionService) {
    this.activityIngestionService = activityIngestionService;
  }

  @PostMapping
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> createActivity(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody ActivityRequest request) {
    var saved = activityIngestionService.save(forAuthenticatedUser(request, jwt.getSubject()));
    return Map.of("id", saved.getId(), "message", "activity stored");
  }

  @PostMapping("/batch")
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> createActivities(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody ActivityBatchRequest request) {
    var authenticatedActivities = request.activities().stream()
        .map(activity -> forAuthenticatedUser(activity, jwt.getSubject()))
        .toList();
    int savedCount = activityIngestionService.saveAll(authenticatedActivities).size();
    return Map.of("saved", savedCount, "message", "activities stored");
  }

  private ActivityRequest forAuthenticatedUser(ActivityRequest request, String keycloakUserId) {
    return new ActivityRequest(keycloakUserId, request.listingId(), request.eventType());
  }
}

