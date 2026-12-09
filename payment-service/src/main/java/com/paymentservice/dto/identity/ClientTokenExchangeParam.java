package com.paymentservice.dto.identity;

import lombok.*;
import lombok.experimental.FieldDefaults;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@FieldDefaults(level = AccessLevel.PRIVATE)
public class ClientTokenExchangeParam {
    String grant_type;
    String client_id;
    @ToString.Exclude
    String client_secret;
    String scope;

    /** Encoded as an application/x-www-form-urlencoded BODY. Never send these as URL query params (they end up in access logs). */
    public org.springframework.util.MultiValueMap<String, String> toForm() {
        org.springframework.util.LinkedMultiValueMap<String, String> form = new org.springframework.util.LinkedMultiValueMap<>();
        if (grant_type != null) form.add("grant_type", grant_type);
        if (client_id != null) form.add("client_id", client_id);
        if (client_secret != null) form.add("client_secret", client_secret);
        if (scope != null) form.add("scope", scope);
        return form;
    }
}
