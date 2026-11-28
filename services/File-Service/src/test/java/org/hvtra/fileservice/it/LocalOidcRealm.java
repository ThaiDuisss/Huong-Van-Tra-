package org.hvtra.fileservice.it;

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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * In-process stand-in for the Keycloak realm {@code hvt}: serves OIDC discovery and the JWKS so that the production
 * JWT decoder of File-Service (signature, issuer, audience, expiry) runs for real, and mints RS256 access tokens for
 * staff users and for registered integration applications ({@code client_credentials} service accounts).
 */
public final class LocalOidcRealm {

    public static final String AUDIENCE = "hvtra-pos";
    public static final String PERMISSION_CLIENT = "hvtra-pos";
    private static final String REALM_PATH = "/realms/hvt";

    private static LocalOidcRealm shared;

    private final HttpServer server;
    private final RSAKey signingKey;
    private final String issuer;

    private LocalOidcRealm() {
        try {
            this.signingKey = new RSAKeyGenerator(2048).keyID("hvt-file-it-key").generate();
            this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (JOSEException ex) {
            throw new IllegalStateException("Cannot generate the test realm signing key", ex);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        this.issuer = "http://127.0.0.1:" + server.getAddress().getPort() + REALM_PATH;
        server.createContext(REALM_PATH + "/.well-known/openid-configuration", this::discovery);
        server.createContext(REALM_PATH + "/protocol/openid-connect/certs", this::certs);
        server.start();
    }

    /** One realm per JVM so that the cached Spring context keeps a valid issuer URI across test classes. */
    public static synchronized LocalOidcRealm shared() {
        if (shared == null) {
            shared = new LocalOidcRealm();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> shared.server.stop(0)));
        }
        return shared;
    }

    public String issuer() {
        return issuer;
    }

    /**
     * Token of a registered integration application: Keycloak service account {@code service-account-<clientId>}
     * with azp={@code clientId}; permissions are client roles of {@code hvtra-pos}.
     */
    public String applicationToken(UUID subject, String clientId, List<String> permissions) {
        return sign(base()
                .subject(subject.toString())
                .claim("azp", clientId)
                .claim("preferred_username", "service-account-" + clientId)
                .claim("realm_access", Map.of("roles", List.of("default-roles-hvt")))
                .claim("resource_access", Map.of(PERMISSION_CLIENT, Map.of("roles", permissions)))
                .build());
    }

    /** Token of a staff member logged in through the POS web client. */
    public String userToken(UUID subject, String username, List<String> realmRoles, List<String> permissions) {
        return sign(base()
                .subject(subject.toString())
                .claim("azp", "hvtra-pos-web")
                .claim("preferred_username", username)
                .claim("realm_access", Map.of("roles", realmRoles))
                .claim("resource_access", Map.of(PERMISSION_CLIENT, Map.of("roles", permissions)))
                .build());
    }

    private JWTClaimsSet.Builder base() {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(List.of(AUDIENCE, "account"))
                .jwtID(UUID.randomUUID().toString())
                .issueTime(Date.from(now))
                .notBeforeTime(Date.from(now.minusSeconds(5)))
                .expirationTime(Date.from(now.plus(Duration.ofMinutes(5))));
    }

    private String sign(JWTClaimsSet claims) {
        try {
            SignedJWT jwt = new SignedJWT(
                    new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signingKey.getKeyID()).build(), claims);
            jwt.sign(new RSASSASigner(signingKey));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Cannot sign test token", ex);
        }
    }

    private void discovery(HttpExchange exchange) throws IOException {
        respond(exchange, "{"
                + "\"issuer\":\"" + issuer + "\","
                + "\"authorization_endpoint\":\"" + issuer + "/protocol/openid-connect/auth\","
                + "\"token_endpoint\":\"" + issuer + "/protocol/openid-connect/token\","
                + "\"jwks_uri\":\"" + issuer + "/protocol/openid-connect/certs\","
                + "\"response_types_supported\":[\"code\"],"
                + "\"subject_types_supported\":[\"public\"],"
                + "\"id_token_signing_alg_values_supported\":[\"RS256\"]"
                + "}");
    }

    private void certs(HttpExchange exchange) throws IOException {
        respond(exchange, new JWKSet(signingKey.toPublicJWK()).toString());
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }
}
