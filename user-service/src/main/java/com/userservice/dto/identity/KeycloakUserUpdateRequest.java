package com.userservice.dto.identity;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Builder;
import lombok.Data;

@Data
@Builder
@JsonInclude(JsonInclude.Include.NON_NULL)
public class KeycloakUserUpdateRequest {
    private Boolean enabled;
    private String firstName;
    private String lastName;
}
