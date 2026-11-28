package org.hvtra.identityservice.auth.service;

import lombok.extern.slf4j.Slf4j;
import org.hvtra.identityservice.auth.client.KeycloakOidcClient;
import org.hvtra.identityservice.auth.config.WebSessionProperties;
import org.hvtra.identityservice.auth.model.WebSessionModels.CompletedLogin;
import org.hvtra.identityservice.auth.model.WebSessionModels.LoginState;
import org.hvtra.identityservice.auth.model.WebSessionModels.OidcTokenSet;
import org.hvtra.identityservice.auth.model.WebSessionModels.ResolvedSession;
import org.hvtra.identityservice.auth.model.WebSessionModels.StoredSession;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Phiên web kiểu IAM (đối chiếu iam-be): đăng nhập Keycloak (authorization code + PKCE) phía server, giữ token
 * trong Redis theo SID, tự refresh khi gần hết hạn. Trình duyệt chỉ cầm SID (HttpOnly) và CSRF token gắn với SID.
 * <ul>
 *   <li>Hết hạn idle trượt theo request (mặc định 30 phút) và hạn tuyệt đối từ lúc đăng nhập (mặc định 12 giờ).</li>
 *   <li>Refresh một-luồng-mỗi-phiên; chỉ ghi kết quả khi phiên còn tồn tại (không hồi sinh phiên đã đăng xuất).</li>
 * </ul>
 */
@Slf4j
@Service
public class WebSessionService {

    private static final Pattern SID_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{32,128}$");
    private static final Pattern STATE_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{16,128}$");
    private static final int MAX_RETURN_PATH = 1024;
    private static final Duration LOCK_TTL = Duration.ofSeconds(5);
    private static final Duration LOCK_WAIT = Duration.ofSeconds(2);
    private static final long LOCK_POLL_MS = 100;

    private final WebSessionProperties properties;
    private final WebSessionStore store;
    private final KeycloakOidcClient oidcClient;
    private final IdTokenValidator idTokenValidator;
    private final Clock clock;
    private volatile SessionCrypto crypto;
    private volatile CsrfTokens csrfTokens;

    @Autowired
    public WebSessionService(WebSessionProperties properties, WebSessionStore store,
                             KeycloakOidcClient oidcClient, IdTokenValidator idTokenValidator) {
        this(properties, store, oidcClient, idTokenValidator, Clock.systemUTC());
    }

    WebSessionService(WebSessionProperties properties, WebSessionStore store, KeycloakOidcClient oidcClient,
                      IdTokenValidator idTokenValidator, Clock clock) {
        this.properties = properties;
        this.store = store;
        this.oidcClient = oidcClient;
        this.idTokenValidator = idTokenValidator;
        this.clock = clock;
        if (properties.isEnabled()) {
            String missing = properties.missingConfiguration();
            if (missing != null) {
                throw new IllegalStateException("Web session enabled but missing configuration: " + missing);
            }
            this.crypto = new SessionCrypto(properties.getEncryptionKey());
            this.csrfTokens = new CsrfTokens(properties.getCsrfKeys());
            log.info("Web session enabled: {}, idle={}, absolute={}", properties,
                    properties.getIdleTimeout(), properties.getAbsoluteTimeout());
        }
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /** Bắt đầu đăng nhập: trả URL authorize của Keycloak để trình duyệt chuyển tới. */
    public String startLogin(String returnUrl) {
        requireEnabled();
        String state = SessionCrypto.randomToken(32);
        String nonce = SessionCrypto.randomToken(32);
        String codeVerifier = SessionCrypto.randomToken(48);
        store.saveLoginState(state, new LoginState(codeVerifier, nonce, safeReturnPath(returnUrl)),
                properties.getLoginStateTtl());
        return UriComponentsBuilder.fromUriString(properties.authorizationEndpoint())
                .queryParam("response_type", "code")
                .queryParam("client_id", properties.getClientId())
                .queryParam("redirect_uri", properties.redirectUri())
                .queryParam("scope", "openid")
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge", SessionCrypto.pkceChallenge(codeVerifier))
                .queryParam("code_challenge_method", "S256")
                .encode()
                .build()
                .toUriString();
    }

    /** Callback từ Keycloak: đổi code lấy token, tạo phiên với SID MỚI (chống session fixation). */
    public CompletedLogin completeLogin(String code, String state) {
        requireEnabled();
        if (!StringUtils.hasText(code) || state == null || !STATE_PATTERN.matcher(state).matches()) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "Missing or malformed code/state");
        }
        LoginState loginState = store.takeLoginState(state);
        if (loginState == null) {
            throw new WebSessionException(Reason.INVALID_LOGIN, "Unknown, expired or reused login state");
        }
        OidcTokenSet tokens = oidcClient.exchangeCode(code, loginState.codeVerifier());
        String subject = idTokenValidator.validate(tokens.idToken(), loginState.nonce());

        String sessionId = SessionCrypto.randomToken(32);
        String sessionHash = SessionCrypto.sha256Hex(sessionId);
        Instant now = clock.instant();
        StoredSession session = new StoredSession(
                subject,
                tokens.accessToken(),
                accessExpiry(now, tokens),
                crypto().encrypt(tokens.refreshToken()),
                refreshExpiry(now, tokens),
                tokens.idToken(),
                now.getEpochSecond(),
                now.plus(properties.getAbsoluteTimeout()).getEpochSecond(),
                properties.getIdleTimeout().toSeconds());
        store.saveSession(sessionHash, session, sessionTtl(session, now));
        log.info("Web session created: subject={}, session={}", subject, shortHash(sessionHash));
        return new CompletedLogin(sessionId, csrf().issue(sessionId), subject, loginState.returnPath());
    }

    /**
     * Gateway hỏi token cho một SID. {@code touch} = gia hạn idle (request nền như polling thì không gia hạn,
     * giống header X-Background-Request của iam-be). Gần hết hạn token thì refresh. Phiên không còn → empty.
     * Keycloak/Redis lỗi → {@link Reason#UNAVAILABLE}.
     */
    public Optional<ResolvedSession> resolve(String sessionId, boolean touch) {
        requireEnabled();
        return activeSession(sessionId, touch)
                .flatMap(active -> isFresh(active.session())
                        ? Optional.of(active.session())
                        : refreshSession(active.hash(), active.session(), false))
                .map(this::toResolved);
    }

    /** Ép refresh (vd. sau khi đổi quyền) để token mới mang role/permission mới. */
    public Optional<ResolvedSession> forceRefresh(String sessionId) {
        requireEnabled();
        return activeSession(sessionId, true)
                .flatMap(active -> refreshSession(active.hash(), active.session(), true))
                .map(this::toResolved);
    }

    /** Trạng thái phiên cho FE (cũng tính là hoạt động → gia hạn idle). Không trả token. */
    public Optional<Instant> sessionExpiry(String sessionId) {
        requireEnabled();
        return activeSession(sessionId, true).map(active -> expiryOf(active.session(), clock.instant()));
    }

    public String csrfToken(String sessionId) {
        requireEnabled();
        return csrf().issue(sessionId);
    }

    public boolean verifyCsrf(String sessionId, String presented) {
        requireEnabled();
        return isWellFormedSid(sessionId) && csrf().verify(sessionId, presented);
    }

    /** @return subject của phiên vừa kết thúc (để ghi nhật ký), empty nếu không có phiên */
    public Optional<String> logout(String sessionId) {
        requireEnabled();
        if (!isWellFormedSid(sessionId)) {
            return Optional.empty();
        }
        String sessionHash = SessionCrypto.sha256Hex(sessionId);
        StoredSession session = store.findSession(sessionHash);
        if (session == null) {
            return Optional.empty();
        }
        store.deleteSession(sessionHash, session.subject());
        log.info("Web session ended: subject={}, session={}", session.subject(), shortHash(sessionHash));
        oidcClient.logout(decryptQuietly(session.encryptedRefreshToken()));
        return Optional.of(session.subject());
    }

    /** Admin khoá/xoá tài khoản: xoá mọi phiên web của user. Không ném lỗi ra luồng nghiệp vụ. */
    public void logoutAllForUser(String subject) {
        if (!properties.isEnabled() || !StringUtils.hasText(subject)) {
            return;
        }
        try {
            for (String sessionHash : store.sessionHashesOf(subject)) {
                store.deleteSession(sessionHash, subject);
            }
            store.deleteUserIndex(subject);
            log.info("All web sessions ended for subject={}", subject);
        } catch (RuntimeException ex) {
            log.warn("Cannot end web sessions of subject={}: {}", subject, ex.getClass().getSimpleName());
        }
    }

    private record ActiveSession(String hash, StoredSession session) {
    }

    /** Tìm phiên, loại phiên quá hạn tuyệt đối, gia hạn idle nếu cần. */
    private Optional<ActiveSession> activeSession(String sessionId, boolean touch) {
        if (!isWellFormedSid(sessionId)) {
            return Optional.empty();
        }
        String sessionHash = SessionCrypto.sha256Hex(sessionId);
        StoredSession session = store.findSession(sessionHash);
        if (session == null) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        if (!session.absoluteExpiresAt().isAfter(now)) {
            store.deleteSession(sessionHash, session.subject());
            log.info("Web session reached max lifetime: subject={}, session={}", session.subject(), shortHash(sessionHash));
            return Optional.empty();
        }
        if (touch) {
            store.touch(sessionHash, sessionTtl(session, now));
        }
        return Optional.of(new ActiveSession(sessionHash, session));
    }

    private Optional<StoredSession> refreshSession(String sessionHash, StoredSession current, boolean force) {
        if (store.tryLock(sessionHash, LOCK_TTL)) {
            try {
                StoredSession latest = store.findSession(sessionHash);
                if (latest == null) {
                    return Optional.empty();
                }
                if (!force && isFresh(latest)) {
                    return Optional.of(latest);
                }
                return doRefresh(sessionHash, latest);
            } finally {
                store.unlock(sessionHash);
            }
        }
        // Request khác đang refresh cùng phiên: chờ kết quả thay vì dùng refresh token đã bị xoay vòng.
        long deadline = System.nanoTime() + LOCK_WAIT.toNanos();
        while (System.nanoTime() < deadline) {
            sleepQuietly();
            StoredSession latest = store.findSession(sessionHash);
            if (latest == null) {
                return Optional.empty();
            }
            if (latest.accessExpiresAtEpochSecond() != current.accessExpiresAtEpochSecond() || (!force && isFresh(latest))) {
                return Optional.of(latest);
            }
        }
        if (current.accessExpiresAt().isAfter(clock.instant())) {
            return Optional.of(current);
        }
        throw new WebSessionException(Reason.UNAVAILABLE, "Session refresh is still in progress");
    }

    private Optional<StoredSession> doRefresh(String sessionHash, StoredSession session) {
        String refreshToken = decryptQuietly(session.encryptedRefreshToken());
        if (refreshToken == null) {
            store.deleteSession(sessionHash, session.subject());
            return Optional.empty();
        }
        OidcTokenSet tokens;
        try {
            tokens = oidcClient.refresh(refreshToken);
        } catch (WebSessionException ex) {
            if (ex.reason() == Reason.SESSION_EXPIRED) {
                store.deleteSession(sessionHash, session.subject());
                log.info("Web session expired at Keycloak: subject={}, session={}", session.subject(), shortHash(sessionHash));
                return Optional.empty();
            }
            throw ex;
        }
        Instant now = clock.instant();
        String nextRefreshToken = StringUtils.hasText(tokens.refreshToken()) ? tokens.refreshToken() : refreshToken;
        StoredSession refreshed = new StoredSession(
                session.subject(),
                tokens.accessToken(),
                accessExpiry(now, tokens),
                crypto().encrypt(nextRefreshToken),
                refreshExpiry(now, tokens),
                tokens.idToken() != null ? tokens.idToken() : session.idToken(),
                session.createdAtEpochSecond(),
                session.absoluteExpiresAtEpochSecond(),
                session.idleSeconds());
        if (!store.saveSessionIfPresent(sessionHash, refreshed, sessionTtl(refreshed, now))) {
            // Đã đăng xuất trong lúc refresh: bỏ kết quả, thu hồi luôn refresh token vừa nhận.
            log.info("Web session ended during refresh, discarding tokens: session={}", shortHash(sessionHash));
            oidcClient.logout(nextRefreshToken);
            return Optional.empty();
        }
        return Optional.of(refreshed);
    }

    private long accessExpiry(Instant now, OidcTokenSet tokens) {
        return now.plusSeconds(Math.max(tokens.expiresInSeconds(), 1)).getEpochSecond();
    }

    private long refreshExpiry(Instant now, OidcTokenSet tokens) {
        Duration refreshTtl = tokens.refreshExpiresInSeconds() > 0
                ? Duration.ofSeconds(tokens.refreshExpiresInSeconds())
                : properties.getFallbackSessionTtl();
        return now.plus(refreshTtl).getEpochSecond();
    }

    /** TTL Redis = min(idle, còn lại đến hạn tuyệt đối, còn lại của refresh token). */
    private static Duration sessionTtl(StoredSession session, Instant now) {
        long idle = session.idleSeconds();
        long toAbsolute = session.absoluteExpiresAtEpochSecond() - now.getEpochSecond();
        long toRefresh = session.refreshExpiresAtEpochSecond() - now.getEpochSecond();
        return Duration.ofSeconds(Math.max(1, Math.min(idle, Math.min(toAbsolute, toRefresh))));
    }

    private static Instant expiryOf(StoredSession session, Instant now) {
        return now.plus(sessionTtl(session, now));
    }

    private boolean isFresh(StoredSession session) {
        return session.accessExpiresAt().isAfter(clock.instant().plus(properties.getRefreshSkew()));
    }

    private ResolvedSession toResolved(StoredSession session) {
        return new ResolvedSession(session.subject(), session.accessToken(), session.accessExpiresAt());
    }

    /** Chỉ nhận đường dẫn tương đối cùng origin (chống open redirect). */
    static String safeReturnPath(String returnUrl) {
        if (!StringUtils.hasText(returnUrl) || returnUrl.length() > MAX_RETURN_PATH) {
            return "/";
        }
        String value = returnUrl.trim();
        if (!value.startsWith("/") || value.startsWith("//") || value.startsWith("/\\")
                || value.contains("\\") || value.chars().anyMatch(ch -> ch < 0x20 || ch == 0x7f)
                || value.startsWith("/api/auth/")) {
            return "/";
        }
        return value;
    }

    private String decryptQuietly(String encrypted) {
        try {
            return crypto().decrypt(encrypted);
        } catch (IllegalStateException ex) {
            log.warn("Cannot decrypt stored refresh token (key rotated?)");
            return null;
        }
    }

    private SessionCrypto crypto() {
        SessionCrypto current = crypto;
        if (current == null) {
            throw new WebSessionException(Reason.DISABLED, "Web session is disabled");
        }
        return current;
    }

    private CsrfTokens csrf() {
        CsrfTokens current = csrfTokens;
        if (current == null) {
            throw new WebSessionException(Reason.DISABLED, "Web session is disabled");
        }
        return current;
    }

    private void requireEnabled() {
        if (!properties.isEnabled()) {
            throw new WebSessionException(Reason.DISABLED, "Web session is disabled");
        }
    }

    private static boolean isWellFormedSid(String sessionId) {
        return sessionId != null && SID_PATTERN.matcher(sessionId).matches();
    }

    static String shortHash(String sessionHash) {
        return sessionHash.length() > 8 ? sessionHash.substring(0, 8) : sessionHash;
    }

    private static void sleepQuietly() {
        try {
            Thread.sleep(LOCK_POLL_MS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new WebSessionException(Reason.UNAVAILABLE, "Interrupted while waiting for session refresh");
        }
    }
}
