package com.userservice.exception;

import feign.FeignException;
import feign.Request;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** U3: exceptions must map to meaningful statuses in the ApiResponse envelope, never leaking internals. */
class GlobalExceptionHandlerTest {

    record Body(@NotBlank String name) {}

    @RestController
    static class ThrowingController {
        @PostMapping("/validate")
        String validate(@Valid @RequestBody Body body) { return "ok"; }

        @GetMapping("/denied")
        String denied() { throw new AccessDeniedException("Admin access required"); }

        @GetMapping("/missing")
        String missing() { throw new ResourceNotFoundException("User not found"); }

        @GetMapping("/conflict")
        String conflict() { throw new BusinessConflictException("Only accounts pending verification can be verified"); }

        @GetMapping("/bad")
        String bad() { throw new IllegalArgumentException("Avatar file is required"); }

        @GetMapping("/keycloak-conflict")
        String keycloakConflict() { throw feign(409, "{\"errorMessage\":\"User exists with same username\"}"); }

        @GetMapping("/keycloak-down")
        String keycloakDown() { throw feign(503, "internal keycloak detail"); }

        @GetMapping("/boom")
        String boom() { throw new IllegalStateException("jdbc:postgresql://secret-host/db password=hunter2"); }

        @GetMapping("/cookie")
        String cookie(@CookieValue("refresh_token") String token) { return token; }

        private static FeignException feign(int status, String body) {
            Request request = Request.create(Request.HttpMethod.POST, "http://keycloak/admin/realms/x/users",
                    Map.of(), null, StandardCharsets.UTF_8, null);
            return FeignException.errorStatus("IdentityClient#createUser", feign.Response.builder()
                    .status(status).reason("x").request(request)
                    .body(body, StandardCharsets.UTF_8).headers(Map.of()).build());
        }
    }

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new ThrowingController())
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void validationErrorIs400WithFieldMessage() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.message").value(containsString("name")));
    }

    @Test
    void malformedBodyIs400() throws Exception {
        mvc.perform(post("/validate").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void accessDeniedIs403() throws Exception {
        mvc.perform(get("/denied")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void notFoundIs404() throws Exception {
        mvc.perform(get("/missing")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("User not found"));
    }

    @Test
    void businessConflictIs409() throws Exception {
        mvc.perform(get("/conflict")).andExpect(status().isConflict());
    }

    @Test
    void illegalArgumentIs400() throws Exception {
        mvc.perform(get("/bad")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Avatar file is required"));
    }

    @Test
    void keycloakConflictIs409WithoutEchoingDownstreamBody() throws Exception {
        mvc.perform(get("/keycloak-conflict")).andExpect(status().isConflict())
                .andExpect(content().string(not(containsString("errorMessage"))));
    }

    @Test
    void keycloakOutageIs502() throws Exception {
        mvc.perform(get("/keycloak-down")).andExpect(status().isBadGateway())
                .andExpect(content().string(not(containsString("internal keycloak detail"))));
    }

    @Test
    void unexpectedErrorIs500WithoutLeakingMessage() throws Exception {
        mvc.perform(get("/boom")).andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(content().string(not(containsString("hunter2"))))
                .andExpect(content().string(not(containsString("postgresql"))));
    }

    @Test
    void springMvcClientErrorsKeepTheirStatus() throws Exception {
        mvc.perform(get("/cookie")).andExpect(status().isBadRequest());
    }
}
