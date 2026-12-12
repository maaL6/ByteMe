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
            var sampler = monitor.scheduleAtFixedRate(() -> {
                int current = hasher.activeCount();
                assertTrue(current <= limit, "activeCount vượt quá giới hạn: " + current);
                maxObserved.accumulateAndGet(current, Math::max);
            }, 0, 1, TimeUnit.MILLISECONDS);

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
        assertTrue(maxObserved.get() <= limit);
    }

    @Test
    void rejectsWhenPermitWaitTimesOut() throws Exception {
        var hasher = new BCryptPasswordHasher(1, Duration.ofMillis(20));
        String storedHash = hasher.hash("Sample-Test-Password");

        var busyStarted = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Future<Boolean> first = pool.submit(() -> {
                busyStarted.countDown();
                // BCrypt matches takes ~60-100ms, holding the single permit longer than 20ms
                return hasher.matches("Sample-Test-Password", storedHash);
            });
            busyStarted.await();
            // Run rapid contenders to ensure at least one hits the occupied permit for >20ms
            boolean sawBusy = false;
            for (int i = 0; i < 4; i++) {
                try {
                    hasher.matches("Sample-Test-Password", storedHash);
                } catch (PasswordHashingBusyException expected) {
                    sawBusy = true;
                    break;
                }
            }
            assertTrue(first.get(5, TimeUnit.SECONDS));
            assertTrue(sawBusy, "Phải từ chối bằng PasswordHashingBusyException khi chờ quá timeout");
        }
    }
}
