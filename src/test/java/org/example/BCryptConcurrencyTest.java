package org.example;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.example.platform.security.BCryptPasswordHasher;
import org.example.service.PasswordHashingBusyException;
import org.junit.jupiter.api.Test;

class BCryptConcurrencyTest {

    @Test
    void enforcesMaxConcurrentHashingSlotsAcrossThreads() throws Exception {
        int limit = 2;
        var hasher = new BCryptPasswordHasher(limit, Duration.ofSeconds(10));
        String storedHash = hasher.hash("Sample-Test-Password");

        int callers = 8;
        var startGate = new CountDownLatch(1);
        var maxObserved = new AtomicInteger();

        try (var pool = Executors.newFixedThreadPool(callers)) {
            var monitor = Executors.newSingleThreadScheduledExecutor();
            var sampler = monitor.scheduleAtFixedRate(
                    () -> maxObserved.accumulateAndGet(hasher.activeCount(), Math::max),
                    0, 1, TimeUnit.MILLISECONDS);

            try {
                var futures = new ArrayList<Future<Boolean>>();
                for (int i = 0; i < callers; i++) {
                    futures.add(pool.submit(() -> {
                        startGate.await();
                        return hasher.matches("Sample-Test-Password", storedHash);
                    }));
                }
                startGate.countDown();
                for (var f : futures) {
                    assertTrue(f.get(15, TimeUnit.SECONDS));
                }
            } finally {
                sampler.cancel(true);
                monitor.shutdownNow();
            }
        }
        assertEquals(0, hasher.activeCount());
        assertTrue(maxObserved.get() >= 1 && maxObserved.get() <= limit,
                "maxObserved phải nằm trong [1, " + limit + "], thực tế: " + maxObserved.get());
    }

    @Test
    void rejectsWhenPermitWaitTimesOut() throws Exception {
        var hasher = new BCryptPasswordHasher(1, Duration.ofMillis(5));
        String storedHash = hasher.hash("Sample-Test-Password");

        int contenders = 5;
        var barrier = new CyclicBarrier(contenders);
        var successCount = new AtomicInteger();
        var busyCount = new AtomicInteger();

        try (var pool = Executors.newFixedThreadPool(contenders)) {
            var futures = new ArrayList<Future<Void>>();
            for (int i = 0; i < contenders; i++) {
                futures.add(pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    try {
                        assertTrue(hasher.matches("Sample-Test-Password", storedHash));
                        successCount.incrementAndGet();
                    } catch (PasswordHashingBusyException expected) {
                        busyCount.incrementAndGet();
                    }
                    return null;
                }));
            }
            for (var f : futures) {
                f.get(10, TimeUnit.SECONDS);
            }
        }
        assertTrue(successCount.get() >= 1, "Ít nhất 1 luồng phải hoàn thành BCrypt");
        assertTrue(busyCount.get() >= 1, "Phải có luồng bị từ chối bằng PasswordHashingBusyException khi chờ quá 5ms");
    }
}
