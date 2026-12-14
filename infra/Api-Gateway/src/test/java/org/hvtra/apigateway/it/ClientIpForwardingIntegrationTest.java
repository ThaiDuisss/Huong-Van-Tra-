package org.hvtra.apigateway.it;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * NFR-SEC12 (TC-SEC-019): như trên box 1, gateway chạy {@code forward-headers-strategy: framework} sau hai lớp nginx
 * (host ghi đè X-Forwarded-For = IP client, pos-web nối thêm IP bridge Docker). Service phía sau phải nhận IP client
 * thật trong X-Forwarded-For và X-Real-IP.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class ClientIpForwardingIntegrationTest {

    static final GatewayItStubs.EchoService BACKEND = new GatewayItStubs.EchoService();

    @Autowired
    WebTestClient client;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("server.forward-headers-strategy", () -> "framework");
        String routes = "spring.cloud.gateway.server.webflux.routes";
        registry.add(routes + "[0].id", () -> "it-public");
        registry.add(routes + "[0].uri", BACKEND::baseUrl);
        registry.add(routes + "[0].predicates[0]", () -> "Path=/api/public/**");
    }

    @AfterAll
    static void stop() {
        BACKEND.stop();
    }

    @Test
    @SuppressWarnings("unchecked")
    void backendReceivesRealClientIp() {
        Map<String, Object> echo = client.get().uri("/api/public/menu")
                .header("X-Forwarded-For", "203.0.113.7, 172.18.0.1")
                .header("X-Real-IP", "172.18.0.1")
                .header("X-Forwarded-Proto", "https")
                .exchange()
                .expectStatus().isOk()
                .expectBody(Map.class).returnResult().getResponseBody();

        Map<String, String> headers = (Map<String, String>) echo.get("headers");
        assertThat(headers.get("x-real-ip")).isEqualTo("203.0.113.7");
        assertThat(headers.get("x-forwarded-for")).isEqualTo("203.0.113.7");
    }
}
