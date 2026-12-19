package org.hvtra.apigateway.it;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * TC-PERF-009: luồng SSE /api/notifications/stream phải được gateway chuyển tiếp từng event và giữ mở,
 * không gom thành một response có Content-Length rồi đóng sau event đầu tiên.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class SseStreamingIntegrationTest {

    static final HttpServer BACKEND = sseBackend();

    @LocalServerPort
    int port;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        String routes = "spring.cloud.gateway.server.webflux.routes";
        registry.add(routes + "[0].id", () -> "it-public-sse");
        registry.add(routes + "[0].uri", () -> "http://127.0.0.1:" + BACKEND.getAddress().getPort());
        registry.add(routes + "[0].predicates[0]", () -> "Path=/api/public/**");
    }

    @AfterAll
    static void stop() {
        BACKEND.stop(0);
    }

    @Test
    void sseEventsAreStreamedAndConnectionStaysOpen() throws Exception {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/public/stream"))
                .header("Accept", "text/event-stream")
                .timeout(Duration.ofSeconds(20))
                .build();
        long start = System.nanoTime();
        HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
        System.out.println("SSE HEADERS: " + response.headers().map());
        assertThat(response.headers().firstValue("content-length")).isEmpty();

        try (InputStream body = response.body()) {
            String first = readEvent(body);
            long firstMs = (System.nanoTime() - start) / 1_000_000;
            String second = readEvent(body);
            long secondMs = (System.nanoTime() - start) / 1_000_000;
            System.out.println("SSE first@" + firstMs + "ms " + first.strip() + " | second@" + secondMs + "ms " + second.strip());
            assertThat(first).contains("event:connected");
            assertThat(firstMs).isLessThan(1500);
            assertThat(second).contains("event:notification");
        }
    }

    private static String readEvent(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            sb.append((char) c);
            if (sb.toString().endsWith("\n\n")) {
                return sb.toString();
            }
        }
        return sb.toString();
    }

    /** Giống notification-service: gửi "connected" ngay, 2 giây sau gửi một thông báo, rồi giữ luồng thêm. */
    private static HttpServer sseBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
                exchange.sendResponseHeaders(200, 0);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write("event:connected\ndata:ok\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(2000);
                    out.write("event:notification\ndata:{}\n\n".getBytes(StandardCharsets.UTF_8));
                    out.flush();
                    Thread.sleep(3000);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            });
            server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
