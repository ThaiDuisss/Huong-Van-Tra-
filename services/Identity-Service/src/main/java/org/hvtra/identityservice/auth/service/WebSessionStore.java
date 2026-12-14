package org.hvtra.identityservice.auth.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hvtra.identityservice.auth.model.WebSessionModels.LoginState;
import org.hvtra.identityservice.auth.model.WebSessionModels.StoredSession;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Lưu trạng thái đăng nhập và phiên web trong Redis. Khoá phiên là SHA-256 của SID nên lộ Redis
 * cũng không dùng lại được cookie. Redis lỗi → {@link Reason#UNAVAILABLE} (fail-closed).
 */
@Component
public class WebSessionStore {

    static final String STATE_PREFIX = "hvt:auth:state:";
    static final String SESSION_PREFIX = "hvt:sess:";
    static final String USER_INDEX_PREFIX = "hvt:user-sess:";
    static final String LOCK_PREFIX = "hvt:sess-lock:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public WebSessionStore(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public void saveLoginState(String state, LoginState loginState, Duration ttl) {
        run(() -> {
            redis.opsForValue().set(STATE_PREFIX + state, write(loginState), ttl);
            return null;
        });
    }

    /** Lấy và xoá trong một lệnh (GETDEL): state chỉ dùng được đúng 1 lần. */
    public LoginState takeLoginState(String state) {
        String json = run(() -> redis.opsForValue().getAndDelete(STATE_PREFIX + state));
        return json == null ? null : read(json, LoginState.class);
    }

    public void saveSession(String sessionHash, StoredSession session, Duration ttl) {
        run(() -> {
            redis.opsForValue().set(SESSION_PREFIX + sessionHash, write(session), ttl);
            String indexKey = USER_INDEX_PREFIX + session.subject();
            redis.opsForSet().add(indexKey, sessionHash);
            Long currentTtl = redis.getExpire(indexKey);
            if (currentTtl == null || currentTtl < ttl.toSeconds()) {
                redis.expire(indexKey, ttl);
            }
            return null;
        });
    }

    /**
     * Chỉ ghi khi phiên CÒN tồn tại (SET ... XX), giống iam-be WebRefreshCoordinator: refresh xong đúng lúc người
     * dùng đăng xuất thì không được làm phiên sống lại.
     *
     * @return false nếu phiên đã bị xoá trong lúc refresh
     */
    public boolean saveSessionIfPresent(String sessionHash, StoredSession session, Duration ttl) {
        Boolean written = run(() -> redis.opsForValue().setIfPresent(SESSION_PREFIX + sessionHash, write(session), ttl));
        return Boolean.TRUE.equals(written);
    }

    /** Gia hạn idle (trượt). Phiên đã bị xoá thì không làm gì. */
    public void touch(String sessionHash, Duration ttl) {
        run(() -> redis.expire(SESSION_PREFIX + sessionHash, ttl));
    }

    public StoredSession findSession(String sessionHash) {
        String json = run(() -> redis.opsForValue().get(SESSION_PREFIX + sessionHash));
        return json == null ? null : read(json, StoredSession.class);
    }

    public void deleteSession(String sessionHash, String subject) {
        run(() -> {
            redis.delete(SESSION_PREFIX + sessionHash);
            if (subject != null) {
                redis.opsForSet().remove(USER_INDEX_PREFIX + subject, sessionHash);
            }
            return null;
        });
    }

    public Set<String> sessionHashesOf(String subject) {
        Set<String> members = run(() -> redis.opsForSet().members(USER_INDEX_PREFIX + subject));
        return members == null ? Set.of() : members;
    }

    public void deleteUserIndex(String subject) {
        run(() -> redis.delete(USER_INDEX_PREFIX + subject));
    }

    /** Khoá refresh theo phiên (SET NX + TTL). */
    public boolean tryLock(String sessionHash, Duration ttl) {
        Boolean acquired = run(() -> redis.opsForValue().setIfAbsent(LOCK_PREFIX + sessionHash, "1", ttl));
        return Boolean.TRUE.equals(acquired);
    }

    public void unlock(String sessionHash) {
        run(() -> redis.delete(LOCK_PREFIX + sessionHash));
    }

    private <T> T run(Supplier<T> action) {
        try {
            return action.get();
        } catch (DataAccessException ex) {
            throw new WebSessionException(Reason.UNAVAILABLE, "Session store unavailable: " + ex.getClass().getSimpleName(), ex);
        }
    }

    private String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize session data", ex);
        }
    }

    private <T> T read(String json, Class<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException ex) {
            throw new WebSessionException(Reason.SESSION_EXPIRED, "Stored session is unreadable");
        }
    }
}
