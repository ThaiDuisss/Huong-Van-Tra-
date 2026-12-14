package org.hvtra.apigateway.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.hvtra.apigateway.session.InternalHeaderSigner;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-process stand-ins for the services behind the gateway, bound to loopback on random ports:
 * <ul>
 *     <li>{@link IdentityStub} - Identity-Service: {@code POST /internal/identity/sessions/resolve} (verifies the
 *     gateway's HMAC service headers like {@code InternalHeaderAuthenticationFilter}) and the public
 *     {@code /api/identity/public/auth/**} endpoints reached through the {@code /api/auth/**} route;</li>
 *     <li>{@link EchoService} - a downstream service that answers with the method, path and headers it received.</li>
 * </ul>
 */
final class GatewayItStubs {

    private static final ObjectMapper JSON = new ObjectMapper();

    private GatewayItStubs() {
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.start();
            return server;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static void respond(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = body == null ? new byte[0] : JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }

    private static Map<String, String> headers(HttpExchange exchange) {
        Map<String, String> headers = new TreeMap<>();
        exchange.getRequestHeaders().forEach((name, values) ->
                headers.put(name.toLowerCase(Locale.ROOT), String.join(",", values)));
        return headers;
    }

    /** One call of the gateway to the resolve endpoint. */
    record ResolveCall(String sessionId, boolean touch, boolean signatureValid, String userId) {
    }

    /** One request that reached the public auth endpoints of Identity. */
    record AuthCall(String method, String path, Map<String, String> headers) {
    }

    static final class IdentityStub {

        private final HttpServer server = start();
        private final String headerSecret;
        private final Map<String, Object> sessions = new ConcurrentHashMap<>();
        final List<ResolveCall> resolveCalls = new CopyOnWriteArrayList<>();
        final List<AuthCall> authCalls = new CopyOnWriteArrayList<>();

        IdentityStub(String headerSecret) {
            this.headerSecret = headerSecret;
            server.createContext("/internal/identity/sessions/resolve", this::resolve);
            server.createContext("/api/identity/public/auth/", this::publicAuth);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void activeSession(String sessionId, String accessToken, long expiresAtEpochSecond) {
            sessions.put(sessionId, Map.of("active", true, "subject", "11111111-1111-1111-1111-111111111111",
                    "accessToken", accessToken, "expiresAt", expiresAtEpochSecond));
        }

        /** Identity cannot reach Redis/Keycloak for this session: answers 503 IAM_UNAVAILABLE. */
        void unavailableSession(String sessionId) {
            sessions.put(sessionId, 503);
        }

        long resolveCallsFor(String sessionId) {
            return resolveCalls.stream().filter(call -> call.sessionId().equals(sessionId)).count();
        }

        void stop() {
            server.stop(0);
        }

        private void resolve(HttpExchange exchange) throws IOException {
            String userId = exchange.getRequestHeaders().getFirst("X-User-ID");
            String roles = exchange.getRequestHeaders().getFirst("X-User_Roles");
            String requestId = exchange.getRequestHeaders().getFirst("X-Request-ID");
            String authorization = exchange.getRequestHeaders().getFirst("Authorization");
            String signature = exchange.getRequestHeaders().getFirst("X-Signature");
            boolean valid = userId != null && roles != null && requestId != null && authorization != null
                    && InternalHeaderSigner.signContext(headerSecret, userId, roles, requestId, authorization).equals(signature);
            JsonNode body = JSON.readTree(exchange.getRequestBody());
            String sessionId = body.path("sessionId").asText();
            resolveCalls.add(new ResolveCall(sessionId, body.path("touch").asBoolean(true), valid, userId));
            if (!valid || !"service:api-gateway".equals(userId)) {
                respond(exchange, 403, Map.of("code", "FORBIDDEN"));
                return;
            }
            Object session = sessions.get(sessionId);
            if (session instanceof Integer status) {
                respond(exchange, status, Map.of("code", "IAM_UNAVAILABLE"));
            } else if (session != null) {
                respond(exchange, 200, session);
            } else {
                respond(exchange, 200, Map.of("active", false));
            }
        }

        private void publicAuth(HttpExchange exchange) throws IOException {
            authCalls.add(new AuthCall(exchange.getRequestMethod(), exchange.getRequestURI().getPath(), headers(exchange)));
            respond(exchange, 204, null);
        }
    }

    static final class EchoService {

        private final HttpServer server = start();
        final List<Map<String, String>> received = new CopyOnWriteArrayList<>();

        EchoService() {
            server.createContext("/", this::echo);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        void stop() {
            server.stop(0);
        }

        private void echo(HttpExchange exchange) throws IOException {
            Map<String, String> headers = headers(exchange);
            received.add(headers);
            exchange.getRequestBody().readAllBytes();
            respond(exchange, 200, Map.of(
                    "method", exchange.getRequestMethod(),
                    "path", exchange.getRequestURI().getPath(),
                    "headers", headers));
        }
    }

}
