package org.example.platform.security;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.composite.CompositeMeterRegistry;
import org.example.service.PasswordHasher;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Pha 2 (ADR-06): nhớ ngắn hạn các lần xác thực mật khẩu ĐÃ THÀNH CÔNG để lần đăng nhập lặp lại
 * với đúng thông tin đó không phải chạy lại BCrypt (khoảng 70 ms CPU mỗi lần, cost 10).
 *
 * <ul>
 *   <li>Khóa cache là chuỗi hash BCrypt đã lưu (có salt riêng). Đổi mật khẩu thì hash đổi, mục cũ
 *       không bao giờ khớp nữa: tự vô hiệu, không cần sự kiện xóa cache.</li>
 *   <li>Giá trị là HMAC-SHA256(khóa ngẫu nhiên 256 bit, hash || 0x00 || mật khẩu). Khóa sinh lúc khởi động,
 *       chỉ nằm trong RAM, không ghi ra đĩa hay log. Không lưu mật khẩu.</li>
 *   <li>Chỉ kết quả ĐÚNG được nhớ. Mật khẩu sai (kể cả khi đã có mục cho hash đó) luôn chạy BCrypt
 *       đầy đủ, nên thời gian phản hồi của lần thử sai không đổi: không tạo kênh dò thời gian.</li>
 *   <li>Có hạn: TTL cố định tính từ lần BCrypt thành công và giới hạn số mục.</li>
 * </ul>
 *
 * Các kiểm tra khác của đăng nhập (tài khoản tồn tại, trạng thái ACTIVE, giới hạn tần suất) vẫn chạy
 * ở mọi lần vì nằm ngoài lớp này.
 */
public final class VerifiedCredentialCache implements PasswordHasher {
    private record Entry(byte[] digest, long expiresAt) {}

    private final PasswordHasher delegate;
    private final SecretKeySpec key;
    private final long ttlNanos;
    private final int maxEntries;
    private final LongSupplier ticker;
    private final Map<String, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicLong nextSweep = new AtomicLong();
    private final Counter hits;
    private final Counter misses;
    private final Timer slowPath;

    public VerifiedCredentialCache(PasswordHasher delegate, Duration ttl, int maxEntries, MeterRegistry meters) {
        this(delegate, ttl, maxEntries, meters, System::nanoTime, new SecureRandom());
    }

    VerifiedCredentialCache(PasswordHasher delegate, Duration ttl, int maxEntries, MeterRegistry meters,
                            LongSupplier ticker, SecureRandom random) {
        if (ttl.isNegative() || ttl.isZero() || maxEntries < 1)
            throw new IllegalArgumentException("TTL phải dương và maxEntries >= 1");
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        this.delegate = delegate;
        this.key = new SecretKeySpec(secret, "HmacSHA256");
        this.ttlNanos = ttl.toNanos();
        this.maxEntries = maxEntries;
        this.ticker = ticker;
        MeterRegistry registry = meters != null ? meters : new CompositeMeterRegistry();
        this.hits = Counter.builder("byteme.auth.verified_cache").tag("result", "hit")
                .description("Đăng nhập khớp cache, bỏ qua BCrypt").register(registry);
        this.misses = Counter.builder("byteme.auth.verified_cache").tag("result", "miss")
                .description("Đăng nhập phải chạy BCrypt").register(registry);
        this.slowPath = Timer.builder("byteme.auth.password_verify")
                .description("Thời gian chạy BCrypt khi không khớp cache").register(registry);
        registry.gauge("byteme.auth.verified_cache.size", entries, Map::size);
    }

    @Override public String hash(String rawPassword) {
        return delegate.hash(rawPassword);
    }

    @Override public boolean matches(String rawPassword, String storedHash) {
        if (rawPassword == null || storedHash == null) return delegate.matches(rawPassword, storedHash);
        long now = ticker.getAsLong();
        byte[] digest = digest(rawPassword, storedHash);
        Entry entry = entries.get(storedHash);
        if (entry != null && now - entry.expiresAt() < 0 && MessageDigest.isEqual(entry.digest(), digest)) {
            hits.increment();
            return true;
        }
        misses.increment();
        long started = System.nanoTime();
        boolean matched = delegate.matches(rawPassword, storedHash);
        slowPath.record(System.nanoTime() - started, java.util.concurrent.TimeUnit.NANOSECONDS);
        if (matched) remember(storedHash, digest, now);
        return matched;
    }

    int size() {
        return entries.size();
    }

    private void remember(String storedHash, byte[] digest, long now) {
        sweepExpired(now);
        // Đầy (sau khi dọn mục hết hạn): không nhớ thêm, đăng nhập vẫn đúng chỉ là chậm hơn.
        if (entries.size() >= maxEntries && !entries.containsKey(storedHash)) return;
        entries.put(storedHash, new Entry(digest, now + ttlNanos));
    }

    private void sweepExpired(long now) {
        long scheduled = nextSweep.get();
        // Tối đa một lượt dọn mỗi TTL/4, do đúng một luồng thắng CAS thực hiện.
        if (now - scheduled < 0 || !nextSweep.compareAndSet(scheduled, now + Math.max(1, ttlNanos / 4))) return;
        entries.entrySet().removeIf(e -> now - e.getValue().expiresAt() >= 0);
    }

    private byte[] digest(String rawPassword, String storedHash) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            mac.update(storedHash.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) 0);
            return mac.doFinal(rawPassword.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 không khả dụng", e);
        }
    }
}
