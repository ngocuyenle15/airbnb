package com.ratingservice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class RatingDTO {
  private String id;
  private String listingId;
  private String userId;
  @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
  private String hostId;
  @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
  private String bookingId;
  private Double overallRating;
  private Double cleanliness;
  private Double accuracy;
  private Double checkIn;
  private Double communication;
  private Double location;
  private Double value;
  private String review;
  private String reviewerFullName;
  private String reviewerAvatarUrl;
  private String reviewerLocation;
  private List<RatingPhotoDTO> photos;
  private LocalDateTime createdAt;
}


