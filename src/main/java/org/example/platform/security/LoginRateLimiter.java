package org.example.platform.security;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;

public final class LoginRateLimiter {
    public static final int DEFAULT_REGISTER_IP_LIMIT = 30;
    static final int DEFAULT_MAX_BUCKETS_PER_NAMESPACE = 100_000;

    public static final class LimitExceeded extends RuntimeException {
        private final long retry;
        public LimitExceeded(long retry) { super("RATE_LIMITED"); this.retry = retry; }
        public long retryAfter() { return retry; }
    }

    private record Bucket(long start, int count) {}

    private final Map<String, Bucket> loginEmailBuckets = new LinkedHashMap<>();
    private final Map<String, Bucket> loginIpBuckets = new LinkedHashMap<>();
    private final Map<String, Bucket> registerIpBuckets = new LinkedHashMap<>();
    private final Clock clock;
    private final int emailLimit;
    private final int ipLimit;
    private final int registerIpLimit;
    private final long window;
    private final int maxBucketsPerNamespace;
    private long nextCleanup;

    public LoginRateLimiter(Clock clock, int emailLimit, int ipLimit, long window) {
        this(clock, emailLimit, ipLimit, DEFAULT_REGISTER_IP_LIMIT, window, DEFAULT_MAX_BUCKETS_PER_NAMESPACE);
    }

    public LoginRateLimiter(Clock clock, int emailLimit, int ipLimit, int registerIpLimit, long window) {
        this(clock, emailLimit, ipLimit, registerIpLimit, window, DEFAULT_MAX_BUCKETS_PER_NAMESPACE);
    }

    public LoginRateLimiter(Clock clock, int emailLimit, int ipLimit, int registerIpLimit, long window,
                            int maxBucketsPerNamespace) {
        if (emailLimit <= 0 || ipLimit <= 0 || registerIpLimit <= 0 || window <= 0 || maxBucketsPerNamespace <= 0) {
            throw new IllegalArgumentException("Quota phải dương");
        }
        this.clock = clock;
        this.emailLimit = emailLimit;
        this.ipLimit = ipLimit;
        this.registerIpLimit = registerIpLimit;
        this.window = window;
        this.maxBucketsPerNamespace = maxBucketsPerNamespace;
    }

    public void email(String email) {
        take(loginEmailBuckets, normalizeKey(email), emailLimit);
    }

    public void ip(String ip) {
        take(loginIpBuckets, normalizeKey(ip), ipLimit);
    }

    public void registerIp(String ip) {
        take(registerIpBuckets, normalizeKey(ip), registerIpLimit);
    }

    private synchronized void take(Map<String, Bucket> buckets, String key, int limit) {
        long now = clock.instant().getEpochSecond();
        if (now >= nextCleanup) {
            pruneExpired(loginEmailBuckets, now);
            pruneExpired(loginIpBuckets, now);
            pruneExpired(registerIpBuckets, now);
            nextCleanup = now + window;
        }
        Bucket old = buckets.get(key);
        if (old != null && now >= old.start() + window) {
            buckets.remove(key);
            old = null;
        }
        if (old != null && old.count() >= limit) {
            throw new LimitExceeded(Math.max(1, old.start() + window - now));
        }
        if (old == null && buckets.size() >= maxBucketsPerNamespace) {
            pruneExpired(buckets, now);
            if (buckets.size() >= maxBucketsPerNamespace) {
                var eldest = buckets.entrySet().iterator();
                if (eldest.hasNext()) {
                    eldest.next();
                    eldest.remove();
                }
            }
        }
        buckets.put(key, old == null ? new Bucket(now, 1) : new Bucket(old.start(), old.count() + 1));
    }

    private void pruneExpired(Map<String, Bucket> buckets, long now) {
        buckets.entrySet().removeIf(e -> now >= e.getValue().start() + window);
    }

    private static String normalizeKey(String key) {
        return key == null ? "unknown" : key;
    }
}
