package org.hvtra.identityservice.it;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.hvtra.commonservice.common_core.domain.constants.HeaderConstants;
import org.hvtra.commonservice.common_core.logging.action.ActionLogPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Boots the whole Identity-Service (profile "test": H2, no Flyway, no Kafka/Eureka) in STRICT auth mode against
 * {@link StubKeycloak}, with the web session feature enabled and Redis replaced by {@link InMemoryRedis}.
 * Paths are the ones Identity serves; Api-Gateway maps {@code /api/auth/**} to {@code /api/identity/public/auth/**}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(IdentityIntegrationTestSupport.RedisTestConfig.class)
abstract class IdentityIntegrationTestSupport {

    protected static final StubKeycloak KEYCLOAK = StubKeycloak.shared();
    protected static final InMemoryRedis REDIS = new InMemoryRedis();
    protected static final String HEADER_SECRET = "identity-test-internal-secret-0123456789";
    protected static final String CSRF_KEY = "it-csrf-key-0123456789abcdef0123456789";
    protected static final String COOKIE = "__Host-HVT_SID";
    protected static final String AUTH = "/api/identity/public/auth";
    protected static final String RESOLVE = "/internal/identity/sessions/resolve";

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected ObjectMapper objectMapper;
    @MockBean
    protected ActionLogPublisher actionLogPublisher;

    @TestConfiguration
    static class RedisTestConfig {
        @Bean
        @Primary
        StringRedisTemplate stringRedisTemplate() {
            return REDIS.template();
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("security.jwt.issuer-uri", KEYCLOAK::issuer);
        registry.add("security.jwt.audience", () -> StubKeycloak.API_AUDIENCE);
        registry.add("security.permission-client-id", () -> StubKeycloak.API_AUDIENCE);
        registry.add("security.internal.auth-mode", () -> "strict");
        registry.add("security.internal.header-secret", () -> HEADER_SECRET);
        registry.add("idp.url", KEYCLOAK::baseUrl);
        registry.add("idp.realm", () -> StubKeycloak.REALM);
        registry.add("idp.client-id", () -> StubKeycloak.LOGIN_CLIENT);
        registry.add("idp.clientSecret", () -> StubKeycloak.LOGIN_SECRET);
        registry.add("idp.admin-client-id", () -> StubKeycloak.ADMIN_CLIENT);
        registry.add("idp.admin-client-secret", () -> StubKeycloak.ADMIN_SECRET);
        registry.add("idp.permission-client-id", () -> StubKeycloak.API_AUDIENCE);
        registry.add("idp.public-issuer", KEYCLOAK::issuer);
        registry.add("hvtra.web-session.enabled", () -> "true");
        registry.add("hvtra.web-session.public-base-url", () -> "https://pos.example.test");
        registry.add("hvtra.web-session.public-issuer", KEYCLOAK::issuer);
        registry.add("hvtra.web-session.encryption-key", () -> Base64.getEncoder().encodeToString(new byte[32]));
        registry.add("hvtra.web-session.csrf-keys", () -> CSRF_KEY);
        registry.add("hvtra.web-session.cookie-secure", () -> "true");
    }

    @BeforeEach
    void resetInfrastructure() {
        KEYCLOAK.reset();
        REDIS.clear();
    }

    // ===================== browser flow helpers =====================

    /** Result of a completed browser login: the cookies the browser would now hold. */
    protected record Login(String sessionId, String xsrf, String location, List<String> setCookies) {
        Cookie cookie() {
            return new Cookie(COOKIE, sessionId);
        }
    }

    /** GET /login and return the query of the Keycloak authorize URL it redirects to. */
    protected Map<String, String> startLogin(String returnUrl) throws Exception {
        MvcResult result = mvc.perform(get(AUTH + "/login").param("returnUrl", returnUrl)).andReturn();
        String location = result.getResponse().getHeader("Location");
        return UriComponentsBuilder.fromUriString(location).build().getQueryParams().toSingleValueMap()
                .entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                        entry -> URLDecoder.decode(entry.getValue(), StandardCharsets.UTF_8)));
    }

    protected MvcResult callback(String code, String state) throws Exception {
        return mvc.perform(get(AUTH + "/callback").param("code", code).param("state", state)).andReturn();
    }

    /** Full login: /login, sign-in at Keycloak, /callback. */
    protected Login login(String userId, String returnUrl) throws Exception {
        Map<String, String> authorize = startLogin(returnUrl);
        String code = KEYCLOAK.authorize(authorize, userId, null);
        MvcResult result = callback(code, authorize.get("state"));
        List<String> cookies = result.getResponse().getHeaders("Set-Cookie");
        return new Login(cookieValue(cookies, COOKIE), cookieValue(cookies, "XSRF-TOKEN"),
                result.getResponse().getHeader("Location"), cookies);
    }

    protected static String cookieValue(List<String> setCookies, String name) {
        return setCookies.stream().filter(cookie -> cookie.startsWith(name + "="))
                .map(cookie -> cookie.substring(name.length() + 1, cookie.indexOf(';')))
                .findFirst().orElse(null);
    }

    protected JsonNode sessionStatus(String sessionId) throws Exception {
        return json(sessionId == null ? mvc.perform(get(AUTH + "/session"))
                : mvc.perform(get(AUTH + "/session").cookie(new Cookie(COOKIE, sessionId))));
    }

    // ===================== internal (gateway) helpers =====================

    /** POST /internal/identity/sessions/resolve signed with HMAC service headers of {@code caller}. */
    protected ResultActions resolveAs(String caller, String sessionId, boolean touch) throws Exception {
        String correlationId = UUID.randomUUID().toString();
        String authorization = "Bearer " + caller;
        String roles = "SYSTEM";
        return mvc.perform(post(RESOLVE)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + sessionId + "\",\"touch\":" + touch + "}")
                .header(HeaderConstants.HEADER_USER_ID, caller)
                .header(HeaderConstants.HEADER_USER_ROLES, roles)
                .header(HeaderConstants.HEADER_CORRELATION_ID, correlationId)
                .header(HeaderConstants.HEADER_AUTHOR, authorization)
                .header(HeaderConstants.HEADER_SIGNATURE, sign(caller, roles, correlationId, authorization)));
    }

    protected JsonNode resolveAsGateway(String sessionId) throws Exception {
        return json(resolveAs("service:api-gateway", sessionId, true));
    }

    protected static String sign(String userId, String roles, String correlationId, String authorization) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(HEADER_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(
                String.join("\n", userId, roles, correlationId, authorization).getBytes(StandardCharsets.UTF_8)));
    }

    protected JsonNode json(ResultActions actions) throws Exception {
        String body = actions.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return body.isBlank() ? objectMapper.nullNode() : objectMapper.readTree(body);
    }

    protected static String bearer(String token) {
        return "Bearer " + token;
    }
}
