package org.hvtra.identityservice.it;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.hvtra.identityservice.auth.service.SessionCrypto;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * In-process stand-in for the Keycloak realm {@code hvt}, served on loopback for the Identity-Service integration
 * tests. It implements the parts of Keycloak that Identity talks to:
 * <ul>
 *     <li>OIDC discovery and JWKS (RS256), so the production JWT decoders verify real signatures;</li>
 *     <li>the token endpoint: {@code authorization_code} with PKCE S256 verification, {@code refresh_token} with
 *     rotation and {@code invalid_grant} for revoked tokens, {@code client_credentials} for confidential clients;</li>
 *     <li>the logout endpoint (revokes the refresh token);</li>
 *     <li>the Admin REST API subset used by account and application management.</li>
 * </ul>
 * The browser step "user signs in at Keycloak" is simulated with {@link #authorize}.
 */
public final class StubKeycloak {

    public static final String REALM = "hvt";
    public static final String LOGIN_CLIENT = "hvtra-web";
    public static final String LOGIN_SECRET = "it-hvtra-web-secret";
    public static final String ADMIN_CLIENT = "hvtra-identity-admin";
    public static final String ADMIN_SECRET = "it-identity-admin-secret";
    public static final String API_AUDIENCE = "hvtra-pos";
    public static final String POS_CLIENT_UUID = "11111111-aaaa-4bbb-8ccc-000000000001";
    private static final String ADMIN_TOKEN = "it-admin-access-token";

    private static StubKeycloak shared;

    private final ObjectMapper json = new ObjectMapper();
    private final HttpServer server;
    private final RSAKey signingKey;
    private final String baseUrl;
    private final String issuer;

    // ===== state (reset between tests) =====
    private final Map<String, User> users = new ConcurrentHashMap<>();
    private final Map<String, PendingCode> codes = new ConcurrentHashMap<>();
    private final Map<String, String> refreshTokens = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> clients = new ConcurrentHashMap<>();
    private final Map<String, String> clientSecrets = new ConcurrentHashMap<>();
    private final Map<String, Map<String, List<Map<String, Object>>>> clientRoleMappings = new ConcurrentHashMap<>();
    private final List<String> loggedOutRefreshTokens = new CopyOnWriteArrayList<>();
    private final List<String> adminLogouts = new CopyOnWriteArrayList<>();
    private final AtomicInteger refreshCalls = new AtomicInteger();
    private final AtomicInteger codeExchanges = new AtomicInteger();
    private final AtomicInteger deleteWithoutBody = new AtomicInteger();

    /** A realm user that can sign in through the browser flow. */
    public static final class User {
        final String id;
        final String username;
        final List<String> realmRoles;
        final List<String> permissions;
        volatile boolean enabled = true;
        volatile long accessLifetimeSeconds = 300;

        User(String id, String username, List<String> realmRoles, List<String> permissions) {
            this.id = id;
            this.username = username;
            this.realmRoles = realmRoles;
            this.permissions = permissions;
        }
    }

    /** What the simulated Keycloak login page puts into the issued id_token (defaults: correct values). */
    public static final class LoginOverrides {
        String nonce;
        String issuer;
        String codeChallenge;

        public LoginOverrides nonce(String value) {
            this.nonce = value;
            return this;
        }

        public LoginOverrides issuer(String value) {
            this.issuer = value;
            return this;
        }

        public LoginOverrides codeChallenge(String value) {
            this.codeChallenge = value;
            return this;
        }
    }

    private record PendingCode(String userId, String redirectUri, String codeChallenge, String nonce, String issuer) {
    }

    private StubKeycloak() {
        try {
            signingKey = new RSAKeyGenerator(2048).keyID("hvt-it-key").generate();
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException ex) {
            throw new IllegalStateException(ex);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
        issuer = baseUrl + "/realms/" + REALM;
        server.createContext("/", this::dispatch);
        server.start();
        reset();
    }

    public static synchronized StubKeycloak shared() {
        if (shared == null) {
            shared = new StubKeycloak();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> shared.server.stop(0)));
        }
        return shared;
    }

    public String baseUrl() {
        return baseUrl;
    }

    public String issuer() {
        return issuer;
    }

    /** Clears every user, client, code and token; seeds the hvtra-pos permission client. */
    public void reset() {
        users.clear();
        codes.clear();
        refreshTokens.clear();
        clients.clear();
        clientSecrets.clear();
        clientRoleMappings.clear();
        loggedOutRefreshTokens.clear();
        adminLogouts.clear();
        refreshCalls.set(0);
        codeExchanges.set(0);
        deleteWithoutBody.set(0);
        Map<String, Object> pos = new LinkedHashMap<>();
        pos.put("id", POS_CLIENT_UUID);
        pos.put("clientId", API_AUDIENCE);
        pos.put("attributes", Map.of());
        pos.put("protocolMappers", new ArrayList<>());
        clients.put(POS_CLIENT_UUID, pos);
    }

    public User addUser(String id, String username, List<String> realmRoles, List<String> permissions) {
        User user = new User(id, username, realmRoles, permissions);
        users.put(id, user);
        return user;
    }

    public void setAccessLifetime(String userId, long seconds) {
        users.get(userId).accessLifetimeSeconds = seconds;
    }

    public boolean userEnabled(String userId) {
        return users.get(userId).enabled;
    }

    public int refreshCalls() {
        return refreshCalls.get();
    }

    /** DELETE role-mapping requests that arrived without the role list body. */
    public int deleteRequestsWithoutBody() {
        return deleteWithoutBody.get();
    }

    public int codeExchanges() {
        return codeExchanges.get();
    }

    public List<String> loggedOutRefreshTokens() {
        return List.copyOf(loggedOutRefreshTokens);
    }

    public List<String> adminLogouts() {
        return List.copyOf(adminLogouts);
    }

    public int activeRefreshTokensOf(String userId) {
        return (int) refreshTokens.values().stream().filter(userId::equals).count();
    }

    /** Simulates the Keycloak SSO session ending (admin logout, idle timeout at Keycloak). */
    public void endSsoSession(String userId) {
        refreshTokens.values().removeIf(userId::equals);
    }

    public Map<String, Object> clientByClientId(String clientId) {
        return clients.values().stream().filter(c -> clientId.equals(c.get("clientId"))).findFirst().orElse(null);
    }

    /** A client created directly on Keycloak (not through Identity), e.g. an ERP integration made by hand. */
    public void seedForeignClient(String clientId) {
        String uuid = UUID.randomUUID().toString();
        Map<String, Object> client = new LinkedHashMap<>();
        client.put("id", uuid);
        client.put("clientId", clientId);
        client.put("attributes", new LinkedHashMap<>());
        client.put("protocolMappers", new ArrayList<>());
        clients.put(uuid, client);
    }

    /** Simulates someone editing the client in the Keycloak console and removing the hvtra.managed marker. */
    public void removeManagedMarker(String clientId) {
        clientByClientId(clientId).put("attributes", new LinkedHashMap<>());
    }

    public int clientCount() {
        return clients.size();
    }

    public List<String> clientRoleNames(String userId, String clientUuid) {
        return clientRoleMappings.getOrDefault(userId, Map.of()).getOrDefault(clientUuid, List.of()).stream()
                .map(role -> (String) role.get("name")).sorted().toList();
    }

    /** Simulates the browser at the Keycloak login page: validates the authorize request and issues a code. */
    public String authorize(Map<String, String> query, String userId, LoginOverrides overrides) {
        if (!"code".equals(query.get("response_type")) || !LOGIN_CLIENT.equals(query.get("client_id"))
                || !"S256".equals(query.get("code_challenge_method")) || !"openid".equals(query.get("scope"))) {
            throw new IllegalArgumentException("Invalid authorize request: " + query.keySet());
        }
        LoginOverrides o = overrides == null ? new LoginOverrides() : overrides;
        String code = "code-" + UUID.randomUUID();
        codes.put(code, new PendingCode(userId, query.get("redirect_uri"),
                o.codeChallenge != null ? o.codeChallenge : query.get("code_challenge"),
                o.nonce != null ? o.nonce : query.get("nonce"),
                o.issuer != null ? o.issuer : issuer));
        return code;
    }

    /** Access token of a staff member, as the gateway forwards it to Identity in STRICT mode. */
    public String userAccessToken(String userId, String username, List<String> realmRoles, List<String> permissions) {
        return sign(baseClaims(issuer, List.of(API_AUDIENCE, "account"), Duration.ofMinutes(5))
                .subject(userId)
                .claim("azp", LOGIN_CLIENT)
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", realmRoles))
                .claim("resource_access", Map.of(API_AUDIENCE, Map.of("roles", permissions)))
                .build());
    }

    /** client_credentials grant as an integrated application would call it; returns the HTTP status and body. */
    public Map<String, Object> clientCredentials(String clientId, String secret) {
        Map<String, String> form = Map.of("grant_type", "client_credentials", "client_id", clientId, "client_secret", secret);
        return tokenGrant(form);
    }

    // ===================== HTTP =====================

    private void dispatch(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String realm = "/realms/" + REALM;
            if (path.equals(realm + "/.well-known/openid-configuration")) {
                respond(exchange, 200, Map.of("issuer", issuer,
                        "authorization_endpoint", issuer + "/protocol/openid-connect/auth",
                        "token_endpoint", issuer + "/protocol/openid-connect/token",
                        "end_session_endpoint", issuer + "/protocol/openid-connect/logout",
                        "jwks_uri", issuer + "/protocol/openid-connect/certs",
                        "response_types_supported", List.of("code"),
                        "subject_types_supported", List.of("public"),
                        "id_token_signing_alg_values_supported", List.of("RS256")));
            } else if (path.equals(realm + "/protocol/openid-connect/certs")) {
                respondRaw(exchange, 200, new JWKSet(signingKey.toPublicJWK()).toString());
            } else if (path.equals(realm + "/protocol/openid-connect/token")) {
                Map<String, Object> result = tokenGrant(form(exchange));
                int status = (int) result.remove("_status");
                respond(exchange, status, result);
            } else if (path.equals(realm + "/protocol/openid-connect/logout")) {
                Map<String, String> form = form(exchange);
                if (!LOGIN_SECRET.equals(form.get("client_secret"))) {
                    respond(exchange, 401, Map.of("error", "unauthorized_client"));
                    return;
                }
                String token = form.get("refresh_token");
                loggedOutRefreshTokens.add(token);
                refreshTokens.remove(token);
                respondRaw(exchange, 204, null);
            } else if (path.startsWith("/admin/realms/" + REALM + "/")) {
                admin(exchange, path.substring(("/admin/realms/" + REALM).length()));
            } else {
                respond(exchange, 404, Map.of("error", "not_found", "path", path));
            }
        } catch (RuntimeException | IOException ex) {
            System.err.println("StubKeycloak failed on " + exchange.getRequestMethod() + " "
                    + exchange.getRequestURI() + ": " + ex);
            respond(exchange, 500, Map.of("error", ex.getClass().getSimpleName(), "message", String.valueOf(ex.getMessage())));
        }
    }

    private Map<String, Object> tokenGrant(Map<String, String> form) {
        String grant = form.get("grant_type");
        String clientId = form.get("client_id");
        String secret = form.get("client_secret");
        Map<String, Object> result = new LinkedHashMap<>();
        if ("client_credentials".equals(grant)) {
            if (ADMIN_CLIENT.equals(clientId) && ADMIN_SECRET.equals(secret)) {
                result.put("_status", 200);
                result.put("access_token", ADMIN_TOKEN);
                result.put("expires_in", 300);
                return result;
            }
            Map<String, Object> client = clientByClientId(clientId == null ? "" : clientId);
            if (client == null || secret == null || !secret.equals(clientSecrets.get((String) client.get("id")))
                    || !Boolean.TRUE.equals(client.get("serviceAccountsEnabled"))) {
                return error(result, 401, "unauthorized_client");
            }
            if (!Boolean.TRUE.equals(client.get("enabled"))) {
                return error(result, 400, "invalid_client");
            }
            String uuid = (String) client.get("id");
            String saId = "sa-" + uuid;
            List<String> audiences = new ArrayList<>();
            for (Map<String, Object> mapper : mappers(client)) {
                @SuppressWarnings("unchecked")
                Map<String, String> config = (Map<String, String>) mapper.get("config");
                audiences.add(config.get("included.client.audience"));
            }
            String token = sign(baseClaims(issuer, audiences, Duration.ofMinutes(5))
                    .subject(saId)
                    .claim("azp", clientId)
                    .claim("preferred_username", "service-account-" + clientId)
                    .claim("resource_access", Map.of(API_AUDIENCE, Map.of("roles", clientRoleNames(saId, POS_CLIENT_UUID))))
                    .build());
            result.put("_status", 200);
            result.put("access_token", token);
            result.put("expires_in", 300);
            return result;
        }
        if (!LOGIN_CLIENT.equals(clientId) || !LOGIN_SECRET.equals(secret)) {
            return error(result, 401, "unauthorized_client");
        }
        if ("authorization_code".equals(grant)) {
            codeExchanges.incrementAndGet();
            PendingCode pending = codes.remove(form.getOrDefault("code", ""));
            String verifier = form.get("code_verifier");
            if (pending == null || !pending.redirectUri().equals(form.get("redirect_uri")) || verifier == null
                    || !SessionCrypto.pkceChallenge(verifier).equals(pending.codeChallenge())) {
                return error(result, 400, "invalid_grant");
            }
            return issueUserTokens(result, users.get(pending.userId()), pending.nonce(), pending.issuer());
        }
        if ("refresh_token".equals(grant)) {
            refreshCalls.incrementAndGet();
            String userId = refreshTokens.remove(form.getOrDefault("refresh_token", ""));
            if (userId == null || !users.get(userId).enabled) {
                return error(result, 400, "invalid_grant");
            }
            return issueUserTokens(result, users.get(userId), null, issuer);
        }
        return error(result, 400, "unsupported_grant_type");
    }

    private Map<String, Object> issueUserTokens(Map<String, Object> result, User user, String nonce, String idTokenIssuer) {
        String refresh = "rt-" + UUID.randomUUID();
        refreshTokens.put(refresh, user.id);
        result.put("_status", 200);
        result.put("access_token", sign(baseClaims(issuer, List.of(API_AUDIENCE, "account"),
                Duration.ofSeconds(user.accessLifetimeSeconds))
                .subject(user.id)
                .claim("azp", LOGIN_CLIENT)
                .claim("preferred_username", user.username)
                .claim("realm_access", Map.of("roles", user.realmRoles))
                .claim("resource_access", Map.of(API_AUDIENCE, Map.of("roles", user.permissions)))
                .build()));
        result.put("refresh_token", refresh);
        result.put("expires_in", user.accessLifetimeSeconds);
        result.put("refresh_expires_in", 1800);
        result.put("token_type", "Bearer");
        JWTClaimsSet.Builder id = baseClaims(idTokenIssuer, List.of(LOGIN_CLIENT), Duration.ofMinutes(5))
                .subject(user.id)
                .claim("azp", LOGIN_CLIENT)
                .claim("preferred_username", user.username);
        if (nonce != null) {
            id.claim("nonce", nonce);
        }
        result.put("id_token", sign(id.build()));
        return result;
    }

    private static Map<String, Object> error(Map<String, Object> result, int status, String error) {
        result.put("_status", status);
        result.put("error", error);
        result.put("error_description", "stub keycloak: " + error);
        return result;
    }

    // ===================== Admin REST API =====================

    @SuppressWarnings("unchecked")
    private void admin(HttpExchange exchange, String path) throws IOException {
        if (!("Bearer " + ADMIN_TOKEN).equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            respond(exchange, 401, Map.of("error", "HTTP 401 Unauthorized"));
            return;
        }
        String method = exchange.getRequestMethod();
        String query = exchange.getRequestURI().getRawQuery();
        String[] parts = path.substring(1).split("/");
        if (parts[0].equals("roles") && parts.length == 1) {
            List<Map<String, Object>> roles = users.values().stream().flatMap(u -> u.realmRoles.stream()).distinct()
                    .map(name -> role("realm-" + name, name)).toList();
            respond(exchange, 200, roles);
            return;
        }
        if (parts[0].equals("users") && parts.length == 5 && parts[1].startsWith("sa-") && parts[3].equals("clients")) {
            roleMappings(exchange, parts[1], parts[4]);
            return;
        }
        if (parts[0].equals("users") && parts.length >= 2) {
            User user = users.get(parts[1]);
            if (user == null) {
                respond(exchange, 404, Map.of("error", "User not found"));
                return;
            }
            if (parts.length == 2 && method.equals("GET")) {
                respond(exchange, 200, userJson(user));
            } else if (parts.length == 2 && method.equals("PUT")) {
                Map<String, Object> body = json.readValue(exchange.getRequestBody(), Map.class);
                user.enabled = Boolean.TRUE.equals(body.get("enabled"));
                respondRaw(exchange, 204, null);
            } else if (parts.length == 3 && parts[2].equals("logout")) {
                adminLogouts.add(user.id);
                endSsoSession(user.id);
                respondRaw(exchange, 204, null);
            } else if (parts.length == 4 && parts[3].equals("realm")) {
                respond(exchange, 200, user.realmRoles.stream().map(name -> role("realm-" + name, name)).toList());
            } else if (parts.length == 5 && parts[3].equals("clients")) {
                roleMappings(exchange, user.id, parts[4]);
            } else {
                respond(exchange, 404, Map.of("error", "unsupported user path " + path));
            }
            return;
        }
        if (parts[0].equals("users") && parts.length == 1) {
            respond(exchange, 200, List.of());
            return;
        }
        if (!parts[0].equals("clients")) {
            respond(exchange, 404, Map.of("error", "unsupported path " + path));
            return;
        }
        if (parts.length == 1 && method.equals("GET")) {
            String clientId = query == null ? null : URLDecoder.decode(query.replaceFirst("^clientId=", ""), StandardCharsets.UTF_8);
            respond(exchange, 200, clients.values().stream().filter(c -> c.get("clientId").equals(clientId))
                    .map(c -> Map.of("id", c.get("id"), "clientId", c.get("clientId"))).toList());
            return;
        }
        if (parts.length == 1 && method.equals("POST")) {
            Map<String, Object> body = json.readValue(exchange.getRequestBody(), Map.class);
            if (clientByClientId((String) body.get("clientId")) != null) {
                respond(exchange, 409, Map.of("errorMessage", "Client " + body.get("clientId") + " already exists"));
                return;
            }
            String uuid = UUID.randomUUID().toString();
            Map<String, Object> client = new LinkedHashMap<>(body);
            client.put("id", uuid);
            List<Map<String, Object>> mappers = new ArrayList<>();
            for (Map<String, Object> mapper : (List<Map<String, Object>>) body.getOrDefault("protocolMappers", List.of())) {
                Map<String, Object> copy = new LinkedHashMap<>(mapper);
                copy.put("id", UUID.randomUUID().toString());
                mappers.add(copy);
            }
            client.put("protocolMappers", mappers);
            clients.put(uuid, client);
            clientSecrets.put(uuid, "secret-" + UUID.randomUUID());
            exchange.getResponseHeaders().set("Location", baseUrl + "/admin/realms/" + REALM + "/clients/" + uuid);
            respondRaw(exchange, 201, null);
            return;
        }
        Map<String, Object> client = clients.get(parts[1]);
        if (client == null) {
            respond(exchange, 404, Map.of("error", "Could not find client"));
            return;
        }
        String uuid = parts[1];
        if (parts.length == 2) {
            switch (method) {
                case "GET" -> respond(exchange, 200, client);
                case "PUT" -> {
                    Map<String, Object> body = json.readValue(exchange.getRequestBody(), Map.class);
                    Map<String, Object> updated = new LinkedHashMap<>(body);
                    updated.put("id", uuid);
                    updated.put("protocolMappers", client.get("protocolMappers"));
                    clients.put(uuid, updated);
                    respondRaw(exchange, 204, null);
                }
                case "DELETE" -> {
                    clients.remove(uuid);
                    clientSecrets.remove(uuid);
                    respondRaw(exchange, 204, null);
                }
                default -> respond(exchange, 405, Map.of("error", method));
            }
            return;
        }
        switch (parts[2]) {
            case "client-secret" -> {
                if (method.equals("POST")) {
                    clientSecrets.put(uuid, "secret-" + UUID.randomUUID());
                }
                respond(exchange, 200, Map.of("type", "secret", "value", clientSecrets.get(uuid)));
            }
            case "service-account-user" -> {
                if (!Boolean.TRUE.equals(client.get("serviceAccountsEnabled"))) {
                    respond(exchange, 400, Map.of("error", "Service account not enabled"));
                    return;
                }
                respond(exchange, 200, Map.of("id", "sa-" + uuid, "username", "service-account-" + client.get("clientId")));
            }
            case "roles" -> {
                boolean firstPage = query == null || query.contains("first=0");
                respond(exchange, 200, uuid.equals(POS_CLIENT_UUID) && firstPage ? posRoles() : List.of());
            }
            case "protocol-mappers" -> {
                List<Map<String, Object>> mappers = (List<Map<String, Object>>) client.get("protocolMappers");
                if (method.equals("POST")) {
                    Map<String, Object> mapper = new LinkedHashMap<>(json.readValue(exchange.getRequestBody(), Map.class));
                    mapper.put("id", UUID.randomUUID().toString());
                    mappers.add(mapper);
                    respondRaw(exchange, 201, null);
                } else {
                    mappers.removeIf(m -> m.get("id").equals(parts[4]));
                    respondRaw(exchange, 204, null);
                }
            }
            default -> respond(exchange, 404, Map.of("error", "unsupported client path " + path));
        }
    }

    private void roleMappings(HttpExchange exchange, String userId, String clientUuid) throws IOException {
        Map<String, List<Map<String, Object>>> byClient = clientRoleMappings.computeIfAbsent(userId, k -> new ConcurrentHashMap<>());
        List<Map<String, Object>> current = byClient.computeIfAbsent(clientUuid, k -> new CopyOnWriteArrayList<>());
        switch (exchange.getRequestMethod()) {
            case "GET" -> respond(exchange, 200, current);
            case "POST" -> {
                List<Map<String, Object>> add = json.readValue(exchange.getRequestBody(), new TypeReference<>() {
                });
                add.forEach(role -> current.add(role("" + role.get("id"), "" + role.get("name"))));
                respondRaw(exchange, 204, null);
            }
            case "DELETE" -> {
                byte[] raw = exchange.getRequestBody().readAllBytes();
                if (raw.length == 0) {
                    // Keycloak needs the role list in the DELETE body; an empty body is an invalid request.
                    deleteWithoutBody.incrementAndGet();
                    respond(exchange, 400, Map.of("error", "invalid_request", "error_description", "Role list body is required"));
                    return;
                }
                List<Map<String, Object>> remove = json.readValue(raw, new TypeReference<>() {
                });
                Set<Object> names = remove.stream().map(role -> role.get("name")).collect(Collectors.toSet());
                current.removeIf(role -> names.contains(role.get("name")));
                respondRaw(exchange, 204, null);
            }
            default -> respond(exchange, 405, Map.of());
        }
    }

    private static List<Map<String, Object>> posRoles() {
        return List.of(role("r-order-view", "order:view"), role("r-payment-view", "payment:view"),
                role("r-report-view", "report:view"), role("r-file-view", "file:view"), role("r-user-manage", "user:manage"));
    }

    private static Map<String, Object> role(String id, String name) {
        Map<String, Object> role = new LinkedHashMap<>();
        role.put("id", id);
        role.put("name", name);
        return role;
    }

    private Map<String, Object> userJson(User user) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("id", user.id);
        body.put("username", user.username);
        body.put("email", user.username + "@hvt.vn");
        body.put("firstName", user.username);
        body.put("lastName", "IT");
        body.put("enabled", user.enabled);
        body.put("emailVerified", true);
        body.put("createdTimestamp", 1_760_000_000_000L);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> mappers(Map<String, Object> client) {
        return (List<Map<String, Object>>) client.getOrDefault("protocolMappers", List.of());
    }

    // ===================== helpers =====================

    private static JWTClaimsSet.Builder baseClaims(String iss, List<String> audience, Duration lifetime) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(iss)
                .audience(audience)
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(lifetime)));
    }

    private String sign(JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Map<String, String> form(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        return Arrays.stream(body.split("&"))
                .map(pair -> pair.split("=", 2))
                .filter(pair -> pair.length == 2)
                .collect(Collectors.toMap(
                        pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8),
                        (first, second) -> second));
    }

    private void respond(HttpExchange exchange, int status, Object body) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        respondRaw(exchange, status, json.writeValueAsString(body));
    }

    private static void respondRaw(HttpExchange exchange, int status, String body) throws IOException {
        if (body == null) {
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            return;
        }
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (!exchange.getResponseHeaders().containsKey("Content-Type")) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
