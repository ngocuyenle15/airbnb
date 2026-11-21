package com.bookingservice.repository.client;

import com.bookingservice.security.ServiceTokenResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.http.MediaType;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

/**
 * Keycloak token endpoint. Credentials go in the form BODY, never in the query string.
 */
@FeignClient(name = "booking-identity-client", url = "${idp.url}")
public interface IdentityClient {

    @PostMapping(value = "/realms/airbnb/protocol/openid-connect/token",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE)
    ServiceTokenResponse exchangeClientToken(@RequestBody MultiValueMap<String, String> form);
}
