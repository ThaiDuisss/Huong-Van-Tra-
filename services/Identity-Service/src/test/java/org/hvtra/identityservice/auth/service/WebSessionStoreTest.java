package org.hvtra.identityservice.auth.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.hvtra.identityservice.auth.model.WebSessionModels.LoginState;
import org.hvtra.identityservice.auth.model.WebSessionModels.StoredSession;
import org.hvtra.identityservice.auth.service.WebSessionException.Reason;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("WebSessionStore Unit Tests")
class WebSessionStoreTest {

    private static final String STATE = "Qm9vdHN0cmFwU3RhdGVWYWx1ZTAx";
    private static final String HASH = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08";
    private static final String SUBJECT = "550e8400-e29b-41d4-a716-446655440000";
    private static final Duration TTL = Duration.ofMinutes(30);

    @Mock
    private StringRedisTemplate redis;
    @Mock
    private ValueOperations<String, String> values;
    @Mock
    private SetOperations<String, String> sets;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private WebSessionStore store;

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(redis.opsForSet()).thenReturn(sets);
        store = new WebSessionStore(redis, objectMapper);
    }

    private static StoredSession session() {
        return new StoredSession(SUBJECT, "access-1", 1_800_000_300L, "ZW5jcnlwdGVk", 1_800_036_000L,
                "id-token", 1_800_000_000L, 1_800_043_200L, 1800);
    }

    private static RedisConnectionFailureException redisDown() {
        return new RedisConnectionFailureException("Unable to connect to Redis");
    }

    @Nested
    @DisplayName("saveLoginState tests")
    class SaveLoginStateTests {

        @Test
        @DisplayName("saveLoginState writes the JSON login state under hvt:auth:state:<state> with the TTL")
        void saveLoginState_WhenCalled_ShouldWriteJsonWithTtl() throws Exception {
            store.saveLoginState(STATE, new LoginState("verifier-1", "nonce-1", "/orders"), Duration.ofMinutes(10));

            ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
            verify(values).set(eq("hvt:auth:state:" + STATE), json.capture(), eq(Duration.ofMinutes(10)));
            assertThat(objectMapper.readValue(json.getValue(), LoginState.class))
                    .isEqualTo(new LoginState("verifier-1", "nonce-1", "/orders"));
        }

        @Test
        @DisplayName("saveLoginState maps a Redis failure to UNAVAILABLE")
        void saveLoginState_WhenRedisDown_ShouldThrowUnavailable() {
            doThrow(redisDown()).when(values).set(anyString(), anyString(), any(Duration.class));

            assertThatThrownBy(() -> store.saveLoginState(STATE, new LoginState("v", "n", "/"), TTL))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Session store unavailable: RedisConnectionFailureException")
                    .extracting(ex -> ((WebSessionException) ex).reason()).isEqualTo(Reason.UNAVAILABLE);
        }
    }

    @Nested
    @DisplayName("takeLoginState tests")
    class TakeLoginStateTests {

        @Test
        @DisplayName("takeLoginState reads and deletes the state in one GETDEL")
        void takeLoginState_WhenStatePresent_ShouldReturnStateUsingGetAndDelete() throws Exception {
            when(values.getAndDelete("hvt:auth:state:" + STATE))
                    .thenReturn(objectMapper.writeValueAsString(new LoginState("verifier-1", "nonce-1", "/orders")));

            assertThat(store.takeLoginState(STATE)).isEqualTo(new LoginState("verifier-1", "nonce-1", "/orders"));
            verify(values, never()).get(anyString());
        }

        @Test
        @DisplayName("takeLoginState returns null for an unknown or already used state")
        void takeLoginState_WhenStateMissing_ShouldReturnNull() {
            assertThat(store.takeLoginState(STATE)).isNull();
        }

        @Test
        @DisplayName("takeLoginState treats unreadable JSON as an expired session")
        void takeLoginState_WhenJsonUnreadable_ShouldThrowSessionExpired() {
            when(values.getAndDelete("hvt:auth:state:" + STATE)).thenReturn("{not-json");

            assertThatThrownBy(() -> store.takeLoginState(STATE))
                    .isInstanceOf(WebSessionException.class)
                    .hasMessage("Stored session is unreadable")
                    .extracting(ex -> ((WebSessionException) ex).reason()).isEqualTo(Reason.SESSION_EXPIRED);
        }
    }

    @Nested
    @DisplayName("saveSession tests")
    class SaveSessionTests {

        @Test
        @DisplayName("saveSession stores the session, indexes it by subject and extends a shorter index TTL")
        void saveSession_WhenIndexTtlShorter_ShouldExtendIndexTtl() {
            when(redis.getExpire("hvt:user-sess:" + SUBJECT)).thenReturn(60L);

            store.saveSession(HASH, session(), TTL);

            verify(values).set(eq("hvt:sess:" + HASH), anyString(), eq(TTL));
            verify(sets).add("hvt:user-sess:" + SUBJECT, HASH);
            verify(redis).expire("hvt:user-sess:" + SUBJECT, TTL);
        }

        @Test
        @DisplayName("saveSession keeps a longer index TTL of another session of the same user")
        void saveSession_WhenIndexTtlLonger_ShouldNotShortenIndexTtl() {
            when(redis.getExpire("hvt:user-sess:" + SUBJECT)).thenReturn(7200L);

            store.saveSession(HASH, session(), TTL);

            verify(redis, never()).expire(anyString(), any(Duration.class));
        }

        @Test
        @DisplayName("saveSession sets the index TTL when Redis reports none (null)")
        void saveSession_WhenIndexTtlUnknown_ShouldSetIndexTtl() {
            when(redis.getExpire("hvt:user-sess:" + SUBJECT)).thenReturn(null);

            store.saveSession(HASH, session(), TTL);

            verify(redis).expire("hvt:user-sess:" + SUBJECT, TTL);
        }
    }

    @Nested
    @DisplayName("saveSessionIfPresent tests")
    class SaveSessionIfPresentTests {

        @Test
        @DisplayName("saveSessionIfPresent returns true when SET XX wrote the session")
        void saveSessionIfPresent_WhenSessionExists_ShouldReturnTrue() {
            when(values.setIfPresent(eq("hvt:sess:" + HASH), anyString(), eq(TTL))).thenReturn(true);

            assertThat(store.saveSessionIfPresent(HASH, session(), TTL)).isTrue();
        }

        @Test
        @DisplayName("saveSessionIfPresent returns false when the session was deleted meanwhile (false or null reply)")
        void saveSessionIfPresent_WhenSessionDeleted_ShouldReturnFalse() {
            when(values.setIfPresent(eq("hvt:sess:" + HASH), anyString(), eq(TTL))).thenReturn(false);
            assertThat(store.saveSessionIfPresent(HASH, session(), TTL)).isFalse();

            when(values.setIfPresent(eq("hvt:sess:" + HASH), anyString(), eq(TTL))).thenReturn(null);
            assertThat(store.saveSessionIfPresent(HASH, session(), TTL)).isFalse();
        }
    }

    @Nested
    @DisplayName("touch tests")
    class TouchTests {

        @Test
        @DisplayName("touch slides the session key expiry to the new TTL")
        void touch_WhenCalled_ShouldExpireSessionKey() {
            store.touch(HASH, TTL);

            verify(redis).expire("hvt:sess:" + HASH, TTL);
        }
    }

    @Nested
    @DisplayName("findSession tests")
    class FindSessionTests {

        @Test
        @DisplayName("findSession deserializes the stored JSON session")
        void findSession_WhenPresent_ShouldReturnSession() throws Exception {
            when(values.get("hvt:sess:" + HASH)).thenReturn(objectMapper.writeValueAsString(session()));

            assertThat(store.findSession(HASH)).isEqualTo(session());
        }

        @Test
        @DisplayName("findSession returns null when the key does not exist")
        void findSession_WhenMissing_ShouldReturnNull() {
            assertThat(store.findSession(HASH)).isNull();
        }

        @Test
        @DisplayName("findSession maps a Redis failure to UNAVAILABLE (fail closed)")
        void findSession_WhenRedisDown_ShouldThrowUnavailable() {
            when(values.get("hvt:sess:" + HASH)).thenThrow(redisDown());

            assertThatThrownBy(() -> store.findSession(HASH))
                    .extracting(ex -> ((WebSessionException) ex).reason()).isEqualTo(Reason.UNAVAILABLE);
        }
    }

    @Nested
    @DisplayName("deleteSession tests")
    class DeleteSessionTests {

        @Test
        @DisplayName("deleteSession removes the session key and its entry in the user index")
        void deleteSession_WhenSubjectKnown_ShouldRemoveKeyAndIndexEntry() {
            store.deleteSession(HASH, SUBJECT);

            verify(redis).delete("hvt:sess:" + HASH);
            verify(sets).remove("hvt:user-sess:" + SUBJECT, HASH);
        }

        @Test
        @DisplayName("deleteSession with a null subject only removes the session key")
        void deleteSession_WhenSubjectNull_ShouldOnlyRemoveKey() {
            store.deleteSession(HASH, null);

            verify(redis).delete("hvt:sess:" + HASH);
            verify(sets, never()).remove(anyString(), any());
        }
    }

    @Nested
    @DisplayName("sessionHashesOf tests")
    class SessionHashesOfTests {

        @Test
        @DisplayName("sessionHashesOf returns the members of the user index")
        void sessionHashesOf_WhenIndexed_ShouldReturnMembers() {
            when(sets.members("hvt:user-sess:" + SUBJECT)).thenReturn(Set.of(HASH));

            assertThat(store.sessionHashesOf(SUBJECT)).containsExactly(HASH);
        }

        @Test
        @DisplayName("sessionHashesOf returns an empty set when Redis returns null")
        void sessionHashesOf_WhenNoIndex_ShouldReturnEmptySet() {
            when(sets.members("hvt:user-sess:" + SUBJECT)).thenReturn(null);

            assertThat(store.sessionHashesOf(SUBJECT)).isEmpty();
        }
    }

    @Nested
    @DisplayName("deleteUserIndex tests")
    class DeleteUserIndexTests {

        @Test
        @DisplayName("deleteUserIndex deletes hvt:user-sess:<subject>")
        void deleteUserIndex_WhenCalled_ShouldDeleteIndexKey() {
            store.deleteUserIndex(SUBJECT);

            verify(redis).delete("hvt:user-sess:" + SUBJECT);
        }
    }

    @Nested
    @DisplayName("tryLock tests")
    class TryLockTests {

        @Test
        @DisplayName("tryLock acquires the refresh lock with SET NX and a TTL")
        void tryLock_WhenFree_ShouldReturnTrue() {
            when(values.setIfAbsent("hvt:sess-lock:" + HASH, "1", Duration.ofSeconds(5))).thenReturn(true);

            assertThat(store.tryLock(HASH, Duration.ofSeconds(5))).isTrue();
        }

        @Test
        @DisplayName("tryLock returns false when another request holds the lock")
        void tryLock_WhenHeld_ShouldReturnFalse() {
            when(values.setIfAbsent("hvt:sess-lock:" + HASH, "1", Duration.ofSeconds(5))).thenReturn(false);

            assertThat(store.tryLock(HASH, Duration.ofSeconds(5))).isFalse();
        }
    }

    @Nested
    @DisplayName("unlock tests")
    class UnlockTests {

        @Test
        @DisplayName("unlock deletes the lock key")
        void unlock_WhenCalled_ShouldDeleteLockKey() {
            store.unlock(HASH);

            verify(redis).delete("hvt:sess-lock:" + HASH);
        }
    }
}
