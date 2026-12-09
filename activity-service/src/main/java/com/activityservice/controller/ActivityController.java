package com.activityservice.controller;

import com.activityservice.dto.ActivityBatchRequest;
import com.activityservice.dto.ActivityRequest;
import com.activityservice.model.ActivityEventType;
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
import org.springframework.web.server.ResponseStatusException;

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
    var saved = activityIngestionService.save(forAuthenticatedUser(request, jwt));
    return Map.of("id", saved.getId(), "message", "activity stored");
  }

  @PostMapping("/batch")
  @ResponseStatus(HttpStatus.CREATED)
  public Map<String, Object> createActivities(
      @AuthenticationPrincipal Jwt jwt,
      @Valid @RequestBody ActivityBatchRequest request) {
    var authenticatedActivities = request.activities().stream()
        .map(activity -> forAuthenticatedUser(activity, jwt))
        .toList();
    int savedCount = activityIngestionService.saveAll(authenticatedActivities).size();
    return Map.of("saved", savedCount, "message", "activities stored");
  }

  private ActivityRequest forAuthenticatedUser(ActivityRequest request, Jwt jwt) {
    if (request.eventType() == ActivityEventType.BOOKING) {
      if (!isBookingService(jwt)) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "BOOKING activities are service-managed");
      }
      return request;
    }
    return new ActivityRequest(jwt.getSubject(), request.listingId(), request.eventType());
  }

  private boolean isBookingService(Jwt jwt) {
    if (jwt == null) {
      return false;
    }
    Object realmAccess = jwt.getClaims().get("realm_access");
    if (!(realmAccess instanceof Map<?, ?> access)) {
      return false;
    }
    Object roles = access.get("roles");
    if (!(roles instanceof java.util.Collection<?> roleCollection)) {
      return false;
    }
    return roleCollection.contains("SERVICE_BOOKING")
        || roleCollection.contains("ROLE_SERVICE_BOOKING");
  }
}

