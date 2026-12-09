package com.paymentservice.dto.identity;

import lombok.Builder;
import lombok.Data;
import lombok.ToString;

@Data
@Builder
public class TokenExchangeParam {
    private String grant_type;
    private String client_id;
    @ToString.Exclude
    private String client_secret;
    private String username;
    @ToString.Exclude
    private String password;
    private String scope;

    /** Encoded as an application/x-www-form-urlencoded BODY. Never send these as URL query params (they end up in access logs). */
    public org.springframework.util.MultiValueMap<String, String> toForm() {
        org.springframework.util.LinkedMultiValueMap<String, String> form = new org.springframework.util.LinkedMultiValueMap<>();
        if (grant_type != null) form.add("grant_type", grant_type);
        if (client_id != null) form.add("client_id", client_id);
        if (client_secret != null) form.add("client_secret", client_secret);
        if (username != null) form.add("username", username);
        if (password != null) form.add("password", password);
        if (scope != null) form.add("scope", scope);
        return form;
    }
}
