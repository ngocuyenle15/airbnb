package com.discoveryservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Review finding E1: anyone reaching :8761 could register a fake user-service instance. */
@SpringBootTest(properties = {
        "spring.security.user.name=eureka-test",
        "spring.security.user.password=eureka-test-pass"
})
@AutoConfigureMockMvc
class EurekaSecurityTest {

    private static final String FAKE_INSTANCE = """
            {"instance":{"instanceId":"evil:user-service:1","hostName":"evil","app":"USER-SERVICE",
            "ipAddr":"10.6.6.6","status":"UP","port":{"$":8081,"@enabled":"true"},
            "dataCenterInfo":{"@class":"com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo","name":"MyOwn"}}}
            """;

    @Autowired
    MockMvc mvc;

    @Test
    void anonymousCannotRegisterOrReadRegistry() throws Exception {
        mvc.perform(post("/eureka/apps/USER-SERVICE").contentType(MediaType.APPLICATION_JSON).content(FAKE_INSTANCE))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/eureka/apps")).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        mvc.perform(get("/eureka/apps").with(httpBasic("eureka-test", "wrong")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void clientWithCredentialsPassesSecurityWithoutCsrfToken() throws Exception {
        // MockMvc does not run Eureka's Jersey servlet (the endpoint answers 404 here), so this test
        // only proves that Spring Security lets an authenticated, CSRF-less client through.
        int status = mvc.perform(post("/eureka/apps/USER-SERVICE").with(httpBasic("eureka-test", "eureka-test-pass"))
                        .contentType(MediaType.APPLICATION_JSON).content(FAKE_INSTANCE))
                .andReturn().getResponse().getStatus();
        org.assertj.core.api.Assertions.assertThat(status).isNotIn(401, 403);
    }

    @Test
    void healthStaysOpenForProbes() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
