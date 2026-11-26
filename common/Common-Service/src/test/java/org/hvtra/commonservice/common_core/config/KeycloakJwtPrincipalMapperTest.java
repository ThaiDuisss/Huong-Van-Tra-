package org.hvtra.commonservice.common_core.config;

import org.hvtra.commonservice.common_core.domain.entity.InternalUserPrincipal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("KeycloakJwtPrincipalMapper Unit Tests")
class KeycloakJwtPrincipalMapperTest {

    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJ1c2VyIn0.c2lnbmF0dXJl";
    private static final String ISSUER = "https://auth.hvtra.id.vn/realms/hvt";
    private static final String USER_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String SERVICE_SUBJECT = "550e8400-e29b-41d4-a716-446655440010";
    private static final String CORRELATION_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7";

    private final KeycloakJwtPrincipalMapper mapper =
            new KeycloakJwtPrincipalMapper("hvtra-pos", Set.of("order-service", "payment-service"));

    @Nested
    @DisplayName("toPrincipal tests")
    class ToPrincipalTests {

        @Test
        @DisplayName("toPrincipal maps subject, username, issuer, normalized roles and permissions of a user token")
        void toPrincipal_WhenUserToken_ShouldMapClaims() {
            Jwt jwt = userJwt()
                    .claim("realm_access", Map.of("roles", List.of("CASHIER", "offline_access")))
                    .claim("resource_access", Map.of(
                            "hvtra-pos", Map.of("roles", List.of("order:create", "order:view")),
                            "account", Map.of("roles", List.of("manage-account"))))
                    .build();

            InternalUserPrincipal principal = mapper.toPrincipal(jwt, CORRELATION_ID);

            assertEquals(USER_ID, principal.userId());
            assertEquals("sale01", principal.username());
            assertEquals(ISSUER, principal.issuer());
            assertEquals(CORRELATION_ID, principal.correlationId());
            assertEquals(Set.of("SALE_STAFF", "offline_access"), principal.roles());
            assertEquals(Set.of("order:create", "order:view"), principal.permissions());
        }

        @Test
        @DisplayName("toPrincipal turns a trusted service-account token into a SYSTEM service identity")
        void toPrincipal_WhenTrustedServiceAccount_ShouldReturnSystemServiceIdentity() {
            Jwt jwt = serviceJwt("order-service", "service-account-order-service");

            InternalUserPrincipal principal = mapper.toPrincipal(jwt, CORRELATION_ID);

            assertEquals("service:order-service", principal.userId());
            assertEquals("service-account-order-service", principal.username());
            assertEquals(Set.of(KeycloakJwtPrincipalMapper.SYSTEM_ROLE), principal.roles());
            assertNull(principal.permissions());
        }

        @Test
        @DisplayName("toPrincipal treats a service account of an untrusted client as an ordinary user")
        void toPrincipal_WhenUntrustedServiceAccount_ShouldReturnOrdinaryUser() {
            Jwt jwt = serviceJwt("rogue-client", "service-account-rogue-client");

            InternalUserPrincipal principal = mapper.toPrincipal(jwt, CORRELATION_ID);

            assertEquals(SERVICE_SUBJECT, principal.userId());
            assertTrue(principal.roles().isEmpty());
            assertEquals(Set.of(), principal.permissions());
        }

        @Test
        @DisplayName("toPrincipal does not grant SYSTEM to a user who logged in through a trusted client")
        void toPrincipal_WhenTrustedAzpButHumanUsername_ShouldReturnOrdinaryUser() {
            Jwt jwt = serviceJwt("order-service", "alice");

            InternalUserPrincipal principal = mapper.toPrincipal(jwt, CORRELATION_ID);

            assertEquals(SERVICE_SUBJECT, principal.userId());
            assertTrue(principal.roles().isEmpty());
        }

        @Test
        @DisplayName("toPrincipal uses empty strings when the token has no issuer or username")
        void toPrincipal_WhenIssuerAndUsernameMissing_ShouldUseEmptyStrings() {
            Jwt jwt = Jwt.withTokenValue(TOKEN)
                    .header("alg", "RS256")
                    .subject(USER_ID)
                    .issuedAt(Instant.parse("2026-11-25T08:00:00Z"))
                    .expiresAt(Instant.parse("2026-11-25T08:05:00Z"))
                    .build();

            InternalUserPrincipal principal = mapper.toPrincipal(jwt, CORRELATION_ID);

            assertEquals("", principal.username());
            assertEquals("", principal.issuer());
            assertTrue(principal.roles().isEmpty());
            assertEquals(Set.of(), principal.permissions());
        }
    }

    @Nested
    @DisplayName("authorities tests")
    class AuthoritiesTests {

        @Test
        @DisplayName("authorities prefixes roles with ROLE_ and keeps permission names unchanged")
        void authorities_WhenRolesAndPermissions_ShouldPrefixRolesOnly() {
            InternalUserPrincipal principal = new InternalUserPrincipal(
                    USER_ID, "sale01", ISSUER, Set.of("SALE_STAFF", "ROLE_QC"), CORRELATION_ID,
                    Set.of("order:create"));

            assertEquals(Set.of("ROLE_SALE_STAFF", "ROLE_QC", "order:create"), names(mapper.authorities(principal)));
        }

        @Test
        @DisplayName("authorities returns role authorities only when permissions are unknown")
        void authorities_WhenPermissionsNull_ShouldReturnRolesOnly() {
            InternalUserPrincipal principal = new InternalUserPrincipal(
                    "service:order-service", "service-account-order-service", ISSUER, Set.of("SYSTEM"),
                    CORRELATION_ID, null);

            assertEquals(Set.of("ROLE_SYSTEM"), names(mapper.authorities(principal)));
        }

        @Test
        @DisplayName("authorities returns an empty list when the principal has no roles and no permissions")
        void authorities_WhenNoRolesAndNoPermissions_ShouldReturnEmptyList() {
            InternalUserPrincipal principal = new InternalUserPrincipal(
                    USER_ID, "sale01", ISSUER, Set.of(), CORRELATION_ID, Set.of());

            assertTrue(mapper.authorities(principal).isEmpty());
        }
    }

    @Nested
    @DisplayName("trustedServiceClient tests")
    class TrustedServiceClientTests {

        @Test
        @DisplayName("trustedServiceClient returns the client id for a trusted service account")
        void trustedServiceClient_WhenTrustedServiceAccount_ShouldReturnClientId() {
            Jwt jwt = serviceJwt("payment-service", "service-account-payment-service");

            assertEquals("payment-service", mapper.trustedServiceClient(jwt, "service-account-payment-service"));
        }

        @Test
        @DisplayName("trustedServiceClient returns null when azp is missing")
        void trustedServiceClient_WhenAzpMissing_ShouldReturnNull() {
            assertNull(mapper.trustedServiceClient(userJwt().build(), "service-account-order-service"));
        }

        @Test
        @DisplayName("trustedServiceClient returns null when no trusted client is configured")
        void trustedServiceClient_WhenTrustListEmpty_ShouldReturnNull() {
            KeycloakJwtPrincipalMapper noTrust = new KeycloakJwtPrincipalMapper("hvtra-pos");
            Jwt jwt = serviceJwt("order-service", "service-account-order-service");

            assertNull(noTrust.trustedServiceClient(jwt, "service-account-order-service"));
        }
    }

    @Nested
    @DisplayName("roles tests")
    class RolesTests {

        @Test
        @DisplayName("roles normalizes legacy aliases and drops blank or non-string values")
        void roles_WhenAliasesBlankAndNonString_ShouldNormalizeAndFilter() {
            Jwt jwt = userJwt()
                    .claim("realm_access", Map.of("roles", List.of("ADMIN", " QC_STAFF ", "", 42)))
                    .build();

            assertEquals(Set.of("SUPER_ADMIN", "QC"), mapper.roles(jwt));
        }

        @Test
        @DisplayName("roles returns an empty set when realm_access is missing")
        void roles_WhenRealmAccessMissing_ShouldReturnEmptySet() {
            assertTrue(mapper.roles(userJwt().build()).isEmpty());
        }

        @Test
        @DisplayName("roles returns an empty set when realm_access.roles is not a list")
        void roles_WhenRolesNotCollection_ShouldReturnEmptySet() {
            Jwt jwt = userJwt().claim("realm_access", Map.of("roles", "SALE_STAFF")).build();

            assertTrue(mapper.roles(jwt).isEmpty());
        }
    }

    @Nested
    @DisplayName("permissions tests")
    class PermissionsTests {

        @Test
        @DisplayName("permissions reads only the permission client and drops values containing a comma")
        void permissions_WhenClientRolesPresent_ShouldReturnCleanPermissions() {
            Jwt jwt = userJwt()
                    .claim("resource_access", Map.of(
                            "hvtra-pos", Map.of("roles", List.of("order:create", " order:view ", "bad,perm", "")),
                            "account", Map.of("roles", List.of("manage-account"))))
                    .build();

            assertEquals(Set.of("order:create", "order:view"), mapper.permissions(jwt));
        }

        @Test
        @DisplayName("permissions returns an empty set when resource_access is missing")
        void permissions_WhenResourceAccessMissing_ShouldReturnEmptySet() {
            assertEquals(Set.of(), mapper.permissions(userJwt().build()));
        }

        @Test
        @DisplayName("permissions returns an empty set when the permission client has no roles list")
        void permissions_WhenClientHasNoRolesList_ShouldReturnEmptySet() {
            Jwt jwt = userJwt()
                    .claim("resource_access", Map.of("hvtra-pos", Map.of("scope", "openid")))
                    .build();

            assertEquals(Set.of(), mapper.permissions(jwt));
        }
    }

    private static Jwt.Builder userJwt() {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject(USER_ID)
                .issuer(ISSUER)
                .claim("preferred_username", "sale01")
                .issuedAt(Instant.parse("2026-11-25T08:00:00Z"))
                .expiresAt(Instant.parse("2026-11-25T08:05:00Z"));
    }

    private static Jwt serviceJwt(String azp, String preferredUsername) {
        return Jwt.withTokenValue(TOKEN)
                .header("alg", "RS256")
                .subject(SERVICE_SUBJECT)
                .issuer(ISSUER)
                .claim("azp", azp)
                .claim("preferred_username", preferredUsername)
                .issuedAt(Instant.parse("2026-11-25T08:00:00Z"))
                .expiresAt(Instant.parse("2026-11-25T08:05:00Z"))
                .build();
    }

    private static Set<String> names(List<GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.toSet());
    }
}
