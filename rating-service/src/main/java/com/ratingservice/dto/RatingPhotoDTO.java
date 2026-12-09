package com.ratingservice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class RatingPhotoDTO {
  private String id;
  private String imageUrl;
  /** Accepted on write so rating-service can clean up Cloudinary assets, never exposed on public reads. */
  @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
  private String publicId;
  private Integer sortOrder;
  private LocalDateTime createdAt;
}
