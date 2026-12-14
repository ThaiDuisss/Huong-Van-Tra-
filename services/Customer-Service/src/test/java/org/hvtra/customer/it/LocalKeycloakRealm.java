package org.hvtra.customer.it;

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

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * In-process stand-in for the Keycloak realm {@code hvt}, used by the integration tests instead of the real
 * Keycloak server. It serves the three endpoints a service touches:
 * <ul>
 *     <li>{@code /.well-known/openid-configuration} - OIDC discovery read by {@code JwtDecoders.fromIssuerLocation};</li>
 *     <li>{@code /protocol/openid-connect/certs} - the JWKS used to verify RS256 signatures;</li>
 *     <li>{@code /protocol/openid-connect/token} - the {@code client_credentials} grant for service accounts.</li>
 * </ul>
 * Tokens are signed with an RSA key generated per JVM, so every check of the production decoder (signature, issuer,
 * audience, expiry) runs for real.
 */
public final class LocalKeycloakRealm {

    public static final String AUDIENCE = "hvtra-pos";
    public static final String PERMISSION_CLIENT = "hvtra-pos";
    private static final String REALM_PATH = "/realms/hvt";

    private static LocalKeycloakRealm shared;

    private final HttpServer server;
    private final RSAKey signingKey;
    private final RSAKey foreignKey;
    private final String issuer;
    private final Map<String, String> serviceClients;

    private LocalKeycloakRealm(Map<String, String> serviceClients) {
        try {
            this.signingKey = new RSAKeyGenerator(2048).keyID("hvt-it-signing-key").generate();
            this.foreignKey = new RSAKeyGenerator(2048).keyID("hvt-it-signing-key").generate();
            this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException ex) {
            throw new IllegalStateException("Cannot generate the test realm signing key", ex);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        this.serviceClients = Map.copyOf(serviceClients);
        this.issuer = "http://127.0.0.1:" + server.getAddress().getPort() + REALM_PATH;
        server.createContext(REALM_PATH + "/.well-known/openid-configuration", this::discovery);
        server.createContext(REALM_PATH + "/protocol/openid-connect/certs", this::certs);
        server.createContext(REALM_PATH + "/protocol/openid-connect/token", this::token);
        server.start();
    }

    /** One realm per JVM so that the cached Spring context keeps a valid issuer URI across test classes. */
    public static synchronized LocalKeycloakRealm shared() {
        if (shared == null) {
            shared = new LocalKeycloakRealm(Map.of(
                    "order-service", "it-order-service-secret",
                    "rogue-client", "it-rogue-client-secret"));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> shared.server.stop(0)));
        }
        return shared;
    }

    public String issuer() {
        return issuer;
    }

    public String tokenUri() {
        return issuer + "/protocol/openid-connect/token";
    }

    /** Access token of a staff member logged in through the POS web client. */
    public String userToken(String subject, String username, List<String> roles, List<String> permissions) {
        return token(claims -> userClaims(claims, subject, username, roles, permissions));
    }

    /** Valid token in every respect except the claims changed by {@code customizer}. */
    public String userToken(String subject, String username, List<String> roles,
                            Consumer<JWTClaimsSet.Builder> customizer) {
        return token(claims -> {
            userClaims(claims, subject, username, roles, List.of());
            customizer.accept(claims);
        });
    }

    /** Same claims as a valid user token, but signed with a key that the realm JWKS does not publish. */
    public String userTokenSignedWithForeignKey(String subject, String username, List<String> roles) {
        JWTClaimsSet.Builder claims = baseClaims();
        userClaims(claims, subject, username, roles, List.of());
        return sign(claims.build(), foreignKey);
    }

    private static void userClaims(JWTClaimsSet.Builder claims, String subject, String username, List<String> roles,
                                   List<String> permissions) {
        claims.subject(subject)
                .claim("azp", "hvtra-pos-web")
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", roles))
                .claim("resource_access", Map.of(PERMISSION_CLIENT, Map.of("roles", permissions)));
    }

    private String token(Consumer<JWTClaimsSet.Builder> customizer) {
        JWTClaimsSet.Builder claims = baseClaims();
        customizer.accept(claims);
        return sign(claims.build(), signingKey);
    }

    private JWTClaimsSet.Builder baseClaims() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(List.of(AUDIENCE, "account"))
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))));
    }

    private static String sign(JWTClaimsSet claims, RSAKey key) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Cannot sign test token", ex);
        }
    }

    private void discovery(HttpExchange exchange) throws IOException {
        String body = "{"
                + "\"issuer\":\"" + issuer + "\","
                + "\"authorization_endpoint\":\"" + issuer + "/protocol/openid-connect/auth\","
                + "\"token_endpoint\":\"" + tokenUri() + "\","
                + "\"jwks_uri\":\"" + issuer + "/protocol/openid-connect/certs\","
                + "\"response_types_supported\":[\"code\"],"
                + "\"subject_types_supported\":[\"public\"],"
                + "\"id_token_signing_alg_values_supported\":[\"RS256\"]"
                + "}";
        respond(exchange, 200, body);
    }

    private void certs(HttpExchange exchange) throws IOException {
        respond(exchange, 200, new JWKSet(signingKey.toPublicJWK()).toString());
    }

    /** Keycloak semantics: service-account username is {@code service-account-<clientId>}, azp is the client. */
    private void token(HttpExchange exchange) throws IOException {
        Map<String, String> form = parseForm(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String clientId = form.get("client_id");
        if (!"client_credentials".equals(form.get("grant_type"))
                || clientId == null
                || !serviceClients.getOrDefault(clientId, "").equals(form.get("client_secret"))) {
            respond(exchange, 401, "{\"error\":\"unauthorized_client\"}");
            return;
        }
        String accessToken = token(claims -> claims
                .subject(UUID.nameUUIDFromBytes(clientId.getBytes(StandardCharsets.UTF_8)).toString())
                .claim("azp", clientId)
                .claim("preferred_username", "service-account-" + clientId)
                .claim("realm_access", Map.of("roles", List.of("default-roles-hvt"))));
        respond(exchange, 200,
                "{\"access_token\":\"" + accessToken + "\",\"expires_in\":300,\"token_type\":\"Bearer\"}");
    }

    private static Map<String, String> parseForm(String body) {
        return Arrays.stream(body.split("&"))
                .map(pair -> pair.split("=", 2))
                .filter(pair -> pair.length == 2)
                .collect(Collectors.toMap(
                        pair -> URLDecoder.decode(pair[0], StandardCharsets.UTF_8),
                        pair -> URLDecoder.decode(pair[1], StandardCharsets.UTF_8),
                        (first, second) -> second));
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
