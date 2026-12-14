package org.example.platform.security;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.service.PasswordHasher;
import org.junit.jupiter.api.Test;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class VerifiedCredentialCacheTest {
    /** Hasher giả: "hash" = "H:" + mật khẩu, đếm số lần phải chạy phép băm chậm. */
    static final class CountingHasher implements PasswordHasher {
        final AtomicInteger slowCalls = new AtomicInteger();
        @Override public String hash(String raw) { return "H:" + raw; }
        @Override public boolean matches(String raw, String stored) {
            slowCalls.incrementAndGet();
            return stored.equals("H:" + raw);
        }
    }

    final CountingHasher bcrypt = new CountingHasher();
    final AtomicLong clock = new AtomicLong(1_000);
    final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    final VerifiedCredentialCache cache = new VerifiedCredentialCache(
            bcrypt, Duration.ofNanos(100), 3, meters, clock::get, new SecureRandom());

    @Test void repeatedCorrectLoginSkipsSlowHashUntilTtlExpires() {
        assertTrue(cache.matches("secret", "H:secret"));
        assertTrue(cache.matches("secret", "H:secret"));
        assertTrue(cache.matches("secret", "H:secret"));
        assertEquals(1, bcrypt.slowCalls.get());
        assertEquals(2.0, meters.counter("byteme.auth.verified_cache", "result", "hit").count());

        clock.addAndGet(100); // đúng hạn TTL -> hết hiệu lực
        assertTrue(cache.matches("secret", "H:secret"));
        assertEquals(2, bcrypt.slowCalls.get());
    }

    @Test void wrongPasswordAlwaysRunsSlowHashEvenWhenHashIsCached() {
        assertTrue(cache.matches("secret", "H:secret"));
        for (int i = 0; i < 5; i++) assertFalse(cache.matches("guess" + i, "H:secret"));
        assertEquals(6, bcrypt.slowCalls.get(), "lần thử sai không được đi đường tắt (không lộ qua thời gian)");
        // Lần thử sai không xóa mục của người dùng thật.
        assertTrue(cache.matches("secret", "H:secret"));
        assertEquals(6, bcrypt.slowCalls.get());
    }

    @Test void failedVerificationIsNeverCached() {
        assertFalse(cache.matches("secret", "H:other"));
        assertFalse(cache.matches("secret", "H:other"));
        assertEquals(2, bcrypt.slowCalls.get());
        assertEquals(0, cache.size());
    }

    @Test void passwordChangeInvalidatesBecauseKeyIsStoredHash() {
        assertTrue(cache.matches("old", "H:old"));
        // Sau khi đổi mật khẩu, DB lưu hash mới: mật khẩu cũ không còn khớp dù mục cũ chưa hết hạn.
        assertFalse(cache.matches("old", "H:new"));
        assertTrue(cache.matches("new", "H:new"));
        assertEquals(3, bcrypt.slowCalls.get());
    }

    @Test void boundedSizeStillAnswersCorrectlyWhenFull() {
        for (String p : new String[]{"a", "b", "c", "d"}) assertTrue(cache.matches(p, "H:" + p));
        assertEquals(3, cache.size());
        assertTrue(cache.matches("d", "H:d"), "đầy thì không nhớ thêm nhưng kết quả vẫn đúng");
        assertEquals(5, bcrypt.slowCalls.get());
        clock.addAndGet(200); // mọi mục hết hạn -> lượt dọn tiếp theo giải phóng chỗ
        assertTrue(cache.matches("d", "H:d"));
        assertEquals(1, cache.size());
    }

    @Test void nullInputsGoStraightToDelegate() {
        assertFalse(cache.matches(null, "H:x"));
        assertEquals(1, bcrypt.slowCalls.get());
        assertEquals(0, cache.size());
    }

    @Test void realBcryptRoundTrip() {
        var real = new VerifiedCredentialCache(new BCryptPasswordHasher(), Duration.ofMinutes(1), 10, null);
        String stored = real.hash("ByteMeDemo!2026");
        assertTrue(real.matches("ByteMeDemo!2026", stored));
        assertTrue(real.matches("ByteMeDemo!2026", stored));
        assertFalse(real.matches("ByteMeDemo!2027", stored));
        assertThrows(IllegalArgumentException.class, () -> real.matches("x".repeat(73), stored));
    }
}
