package org.example.platform.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.example.service.PasswordHasher;
import org.example.service.PasswordHashingBusyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

public final class BCryptPasswordHasher implements PasswordHasher {
    private static final Duration DEFAULT_ACQUIRE_TIMEOUT = Duration.ofSeconds(30);

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
    private final Semaphore concurrencyLimit;
    private final int maxConcurrent;
    private final long acquireTimeoutMillis;
    private final AtomicInteger activeCount = new AtomicInteger();

    public BCryptPasswordHasher() {
        this(defaultMaxConcurrent(), DEFAULT_ACQUIRE_TIMEOUT);
    }

    public BCryptPasswordHasher(int maxConcurrent) {
        this(maxConcurrent, DEFAULT_ACQUIRE_TIMEOUT);
    }

    public BCryptPasswordHasher(int maxConcurrent, Duration acquireTimeout) {
        if (maxConcurrent <= 0) {
            throw new IllegalArgumentException("maxConcurrent phải dương");
        }
        Objects.requireNonNull(acquireTimeout, "acquireTimeout không được null");
        if (acquireTimeout.isNegative()) {
            throw new IllegalArgumentException("acquireTimeout không được âm");
        }
        this.maxConcurrent = maxConcurrent;
        this.acquireTimeoutMillis = acquireTimeout.toMillis();
        this.concurrencyLimit = new Semaphore(maxConcurrent, true);
    }

    public static int defaultMaxConcurrent() {
        return Math.max(1, Runtime.getRuntime().availableProcessors());
    }

    public int maxConcurrent() {
        return maxConcurrent;
    }

    public int activeCount() {
        return activeCount.get();
    }

    @Override
    public String hash(String rawPassword) {
        requireLength(rawPassword);
        return runLimited(() -> encoder.encode(rawPassword));
    }

    @Override
    public boolean matches(String rawPassword, String storedHash) {
        requireLength(rawPassword);
        return runLimited(() -> encoder.matches(rawPassword, storedHash));
    }

    private <T> T runLimited(Supplier<T> work) {
        boolean acquired;
        try {
            acquired = concurrencyLimit.tryAcquire(acquireTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PasswordHashingBusyException("Bị gián đoạn khi chờ xử lý xác thực mật khẩu.", e);
        }
        if (!acquired) {
            throw new PasswordHashingBusyException("Hệ thống xác thực đang quá tải, vui lòng thử lại.");
        }
        activeCount.incrementAndGet();
        try {
            return work.get();
        } finally {
            activeCount.decrementAndGet();
            concurrencyLimit.release();
        }
    }

    private static void requireLength(String password) {
        if (password == null || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new IllegalArgumentException("Password không được quá 72 byte UTF-8");
        }
    }
}
