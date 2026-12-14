package org.hvtra.identityservice.it;

import org.mockito.invocation.InvocationOnMock;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.mockito.Mockito.mock;

/**
 * Redis replaced at the {@link StringRedisTemplate} level: the real {@code WebSessionStore} (key layout, JSON
 * serialization, GETDEL / SET XX / SET NX semantics, user index) runs unchanged on top of these maps. TTLs are
 * recorded (not enforced) so tests can assert them; expiry is simulated by editing stored values.
 */
public final class InMemoryRedis {

    private final Map<String, String> values = new ConcurrentHashMap<>();
    private final Map<String, Set<String>> sets = new ConcurrentHashMap<>();
    private final Map<String, Duration> ttls = new ConcurrentHashMap<>();
    private final StringRedisTemplate template;

    public InMemoryRedis() {
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class, this::valueOperation);
        @SuppressWarnings("unchecked")
        SetOperations<String, String> setOps = mock(SetOperations.class, this::setOperation);
        template = mock(StringRedisTemplate.class, invocation -> templateOperation(invocation, valueOps, setOps));
    }

    public StringRedisTemplate template() {
        return template;
    }

    public void clear() {
        values.clear();
        sets.clear();
        ttls.clear();
    }

    public Map<String, String> values() {
        return values;
    }

    public Set<String> members(String key) {
        return sets.getOrDefault(key, Set.of());
    }

    public Duration ttl(String key) {
        return ttls.get(key);
    }

    private Object templateOperation(InvocationOnMock invocation, ValueOperations<String, String> valueOps,
                                     SetOperations<String, String> setOps) {
        Object[] args = invocation.getArguments();
        switch (invocation.getMethod().getName()) {
            case "opsForValue":
                return valueOps;
            case "opsForSet":
                return setOps;
            case "delete":
                if (args[0] instanceof Collection<?> keys) {
                    long count = 0;
                    for (Object key : keys) {
                        count += remove((String) key) ? 1 : 0;
                    }
                    return count;
                }
                return remove((String) args[0]);
            case "expire": {
                String key = (String) args[0];
                boolean exists = values.containsKey(key) || sets.containsKey(key);
                if (exists && args[1] instanceof Duration ttl) {
                    ttls.put(key, ttl);
                }
                return exists;
            }
            case "getExpire": {
                Duration ttl = ttls.get((String) args[0]);
                return ttl == null ? -2L : ttl.toSeconds();
            }
            case "toString":
                return "InMemoryRedis";
            case "hasKey":
                return values.containsKey((String) args[0]) || sets.containsKey((String) args[0]);
            default:
                return null;
        }
    }

    private Object valueOperation(InvocationOnMock invocation) {
        Object[] args = invocation.getArguments();
        if (args.length == 0) {
            return "toString".equals(invocation.getMethod().getName()) ? "InMemoryRedis" : null;
        }
        String key = (String) args[0];
        switch (invocation.getMethod().getName()) {
            case "set":
                values.put(key, (String) args[1]);
                ttl(key, args);
                return null;
            case "get":
                return values.get(key);
            case "getAndDelete":
                ttls.remove(key);
                return values.remove(key);
            case "setIfPresent":
                if (!values.containsKey(key)) {
                    return false;
                }
                values.put(key, (String) args[1]);
                ttl(key, args);
                return true;
            case "setIfAbsent":
                if (values.putIfAbsent(key, (String) args[1]) != null) {
                    return false;
                }
                ttl(key, args);
                return true;
            default:
                return null;
        }
    }

    private Object setOperation(InvocationOnMock invocation) {
        Object[] args = invocation.getArguments();
        if (args.length == 0) {
            return "toString".equals(invocation.getMethod().getName()) ? "InMemoryRedis" : null;
        }
        String key = (String) args[0];
        switch (invocation.getMethod().getName()) {
            case "add": {
                Set<String> set = sets.computeIfAbsent(key, k -> ConcurrentHashMap.newKeySet());
                long added = 0;
                for (int i = 1; i < args.length; i++) {
                    added += set.add((String) args[i]) ? 1 : 0;
                }
                return added;
            }
            case "remove": {
                Set<String> set = sets.get(key);
                long removed = 0;
                if (set != null) {
                    for (int i = 1; i < args.length; i++) {
                        removed += set.remove(args[i]) ? 1 : 0;
                    }
                    if (set.isEmpty()) {
                        sets.remove(key);
                    }
                }
                return removed;
            }
            case "members":
                return sets.containsKey(key) ? Set.copyOf(sets.get(key)) : Set.of();
            default:
                return null;
        }
    }

    private void ttl(String key, Object[] args) {
        if (args.length > 2 && args[2] instanceof Duration ttl) {
            ttls.put(key, ttl);
        }
    }

    private boolean remove(String key) {
        ttls.remove(key);
        boolean removed = values.remove(key) != null;
        return sets.remove(key) != null || removed;
    }
}
