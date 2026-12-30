package com.userservice.repository;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs the real Feign clients against a local stub: mocks cannot show an unsupported PATCH or a short timeout. */
@SpringBootTest
@ActiveProfiles("test")
class FeignClientTransportTest {

    private static final List<String> CALLS = new CopyOnWriteArrayList<>();
    private static final HttpServer SERVER = startServer();

    @Autowired
    private ListingServiceClient listingServiceClient;

    @Autowired
    private IdentityClient identityClient;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String url = "http://localhost:" + SERVER.getAddress().getPort();
        registry.add("idp.url", () -> url);
        registry.add("spring.cloud.openfeign.client.config.listing-service.url", () -> url);
    }

    @AfterAll
    static void stop() {
        SERVER.stop(0);
    }

    @Test
    void hostBlockIsSentAsPatchWithTheAdminToken() {
        listingServiceClient.setHostBlocked("Bearer admin", "host-1", Map.of("blocked", true));

        assertThat(CALLS).contains("PATCH /listings/admin/hosts/host-1/blocked Bearer admin {\"blocked\":true}");
    }

    @Test
    void identityClientOutlivesTheThreeSecondDefault() {
        assertThat(identityClient.findUsersByUsername("Bearer client", "guest-one", true)).isEmpty();

        assertThat(CALLS).contains("GET /admin/realms/airbnb/users?username=guest-one&exact=true Bearer client ");
    }

    private static HttpServer startServer() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                CALLS.add(exchange.getRequestMethod() + " " + exchange.getRequestURI() + " "
                        + exchange.getRequestHeaders().getFirst("Authorization") + " " + body);
                byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
                if (exchange.getRequestURI().getPath().startsWith("/admin/realms")) {
                    try {
                        Thread.sleep(3_500);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                    response = "[]".getBytes(StandardCharsets.UTF_8);
                }
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
