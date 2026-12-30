package com.notificationservice.service;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class NotificationStreamServiceTest {

    @RestController
    record StreamController(NotificationStreamService service) {
        @GetMapping("/stream")
        SseEmitter stream() {
            return service.subscribe("user-1");
        }
    }

    @Test
    void evictedTabIsToldBeforeItsStreamIsClosed() throws Exception {
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new StreamController(new NotificationStreamService(60_000L, 3_000L)))
                .build();
        List<MvcResult> tabs = new ArrayList<>();
        for (int i = 0; i <= NotificationStreamService.MAX_EMITTERS_PER_USER; i++) {
            tabs.add(mvc.perform(get("/stream")).andReturn());
        }

        assertThat(tabs.getFirst().getResponse().getContentAsString()).contains("event:connected", "event:evicted");
        assertThat(tabs.getFirst().getAsyncResult(1_000L)).isNull();
        assertThat(tabs.subList(1, tabs.size())).allSatisfy(tab ->
                assertThat(tab.getResponse().getContentAsString()).contains("event:connected").doesNotContain("evicted"));
    }
}
