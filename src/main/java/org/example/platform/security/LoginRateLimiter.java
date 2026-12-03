package org.example.platform.security;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Giới hạn số lần login theo cửa sổ cố định, khóa theo từng key (email/IP).
 *
 * <p>Pha 1 dùng một {@code synchronized} toàn cục trên {@code HashMap}: mọi request login xếp hàng qua
 * một khóa, và lượt dọn rác quét cả map trong khóa đó. Ở đây mỗi key được cập nhật nguyên tử bằng
 * {@link ConcurrentHashMap#compute}, nên hai key khác nhau không chặn nhau. Dọn rác chỉ do một luồng
 * thắng CAS trên {@code nextCleanup} thực hiện, và {@code removeIf} của ConcurrentHashMap xóa có điều
 * kiện theo giá trị nên không xóa nhầm bucket vừa được luồng khác làm mới.
 */
public final class LoginRateLimiter {
    public static final class LimitExceeded extends RuntimeException {
        private final long retry;
        public LimitExceeded(long retry) { super("LOGIN_RATE_LIMITED", null, false, false); this.retry = retry; }
        public long retryAfter() { return retry; }
    }

    static final int MAX_KEYS = 100_000;

    /** {@code count > limit} nghĩa là lượt này bị từ chối; count không tăng quá {@code limit + 1}. */
    private record Bucket(long start, int count) {}

    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final AtomicLong nextCleanup = new AtomicLong();
    private final Clock clock;
    private final int emailLimit, ipLimit;
    private final long window;

    public LoginRateLimiter(Clock clock, int emailLimit, int ipLimit, long window) {
        if (emailLimit <= 0 || ipLimit <= 0 || window <= 0) throw new IllegalArgumentException("Quota phải dương");
        this.clock = clock; this.emailLimit = emailLimit; this.ipLimit = ipLimit; this.window = window;
    }

    public void email(String email) { take("email:" + email, emailLimit); }
    public void ip(String ip) { take("ip:" + ip, ipLimit); }

    private void take(String key, int limit) {
        long now = clock.instant().getEpochSecond();
        cleanupIfDue(now);
        // Chặn map phình vô hạn khi bị rải key mới; key đã có vẫn được xử lý bình thường.
        if (buckets.size() >= MAX_KEYS && !buckets.containsKey(key)) throw new LimitExceeded(window);
        Bucket b = buckets.compute(key, (k, old) -> {
            if (old == null || now >= old.start() + window) return new Bucket(now, 1);
            if (old.count() > limit) return old;
            return new Bucket(old.start(), old.count() + 1);
        });
        if (b.count() > limit) throw new LimitExceeded(Math.max(1, b.start() + window - now));
    }

    private void cleanupIfDue(long now) {
        long due = nextCleanup.get();
        if (now < due || !nextCleanup.compareAndSet(due, now + window)) return;
        buckets.entrySet().removeIf(e -> now >= e.getValue().start() + window);
    }

    int size() { return buckets.size(); }
}
