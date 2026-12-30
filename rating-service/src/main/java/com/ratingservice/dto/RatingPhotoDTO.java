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
  /** Still accepted on write for old clients but ignored: the id is derived from imageUrl. Never exposed on reads. */
  @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
  private String publicId;
  private Integer sortOrder;
  private LocalDateTime createdAt;
}
