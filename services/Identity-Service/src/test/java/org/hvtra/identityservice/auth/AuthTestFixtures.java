package org.hvtra.identityservice.auth;

import org.hvtra.identityservice.auth.config.WebSessionProperties;

import java.time.Duration;
import java.util.Base64;

/** Shared web-session configuration for tests. Contains no real secret. */
public final class AuthTestFixtures {

    public static final String TEST_KEY = Base64.getEncoder().encodeToString(new byte[32]);
    public static final String CSRF_KEY = "test-csrf-key-0123456789abcdef0123456789";

    private AuthTestFixtures() {
    }

    public static WebSessionProperties enabledProperties() {
        return properties(true, TEST_KEY);
    }

    public static WebSessionProperties properties(boolean enabled, String encryptionKey) {
        return new WebSessionProperties(
                enabled,
                "https://pos.example.test/",
                "https://auth.example.test/realms/hvt",
                "http://keycloak.internal:8080",
                "hvt",
                "hvtra-web",
                "test-client-secret",
                "__Host-HVT_SID",
                true,
                encryptionKey,
                Duration.ofMinutes(10),
                Duration.ofSeconds(60),
                Duration.ofHours(12),
                Duration.ofMinutes(30),
                Duration.ofHours(12),
                CSRF_KEY);
    }
}
