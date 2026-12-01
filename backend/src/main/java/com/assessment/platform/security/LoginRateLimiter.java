package com.assessment.platform.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * In-memory sliding-window rate limiter with bounded bucket capacity and automatic expiration cleanup.
 *
 * <p>Single-instance limitation: state is stored in local JVM memory and is not shared across
 * multiple backend replicas. Multi-instance horizontal scaling in a later phase will require a
 * centralized store (such as Redis).
 */
@Component
public class LoginRateLimiter {

    private final int maxAttempts;
    private final long windowSeconds;
    private final long lockoutSeconds;
    private final int maxBuckets;
    private final Clock clock;
    private final ConcurrentHashMap<String, AttemptWindow> buckets = new ConcurrentHashMap<>();

    @Autowired
    public LoginRateLimiter(
            @Value("${app.security.login-rate-limit.max-attempts:5}") int maxAttempts,
            @Value("${app.security.login-rate-limit.window-seconds:60}") long windowSeconds,
            @Value("${app.security.login-rate-limit.lockout-seconds:300}") long lockoutSeconds,
            @Value("${app.security.login-rate-limit.max-buckets:10000}") int maxBuckets) {
        this(maxAttempts, windowSeconds, lockoutSeconds, maxBuckets, Clock.systemUTC());
    }

    public LoginRateLimiter(
            int maxAttempts,
            long windowSeconds,
            long lockoutSeconds,
            int maxBuckets,
            Clock clock) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.lockoutSeconds = Math.max(1L, lockoutSeconds);
        this.maxBuckets = Math.max(16, maxBuckets);
        this.clock = clock;
    }

    public boolean isBlocked(String key) {
        Instant now = clock.instant();
        AtomicReference<Boolean> blocked = new AtomicReference<>(false);
        buckets.computeIfPresent(key, (k, window) -> {
            if (isExpired(window, now)) {
                return null;
            }
            if (window.blockedUntil != null && now.isBefore(window.blockedUntil)) {
                blocked.set(true);
            }
            return window;
        });
        return blocked.get();
    }

    public long remainingBlockSeconds(String key) {
        Instant now = clock.instant();
        AtomicReference<Long> remaining = new AtomicReference<>(0L);
        buckets.computeIfPresent(key, (k, window) -> {
            if (isExpired(window, now)) {
                return null;
            }
            if (window.blockedUntil != null && now.isBefore(window.blockedUntil)) {
                remaining.set(Math.max(1L, window.blockedUntil.getEpochSecond() - now.getEpochSecond()));
            }
            return window;
        });
        return remaining.get();
    }

    public void recordFailure(String key) {
        Instant now = clock.instant();
        if (!buckets.containsKey(key) && buckets.size() >= maxBuckets) {
            evictExpired(now);
            enforceMaxCapacity();
        }
        buckets.compute(key, (k, existing) -> {
            if (existing == null || isWindowElapsed(existing, now)) {
                int attempts = 1;
                Instant blockedUntil = attempts >= maxAttempts ? now.plusSeconds(lockoutSeconds) : null;
                return new AttemptWindow(now, attempts, blockedUntil);
            }
            if (existing.blockedUntil != null && now.isBefore(existing.blockedUntil)) {
                return existing;
            }
            int nextAttempts = existing.attempts + 1;
            Instant nextBlockedUntil = nextAttempts >= maxAttempts ? now.plusSeconds(lockoutSeconds) : null;
            return new AttemptWindow(existing.windowStart, nextAttempts, nextBlockedUntil);
        });
    }

    public void recordSuccess(String key) {
        buckets.remove(key);
    }

    public void clearAll() {
        buckets.clear();
    }

    @Scheduled(fixedDelayString = "${app.security.login-rate-limit.cleanup-interval-ms:60000}")
    public void cleanupExpiredEntries() {
        evictExpired(clock.instant());
    }

    public int evictExpiredNow() {
        return evictExpired(clock.instant());
    }

    public int size() {
        return buckets.size();
    }

    private int evictExpired(Instant now) {
        int removed = 0;
        for (String key : buckets.keySet()) {
            AtomicReference<Boolean> wasRemoved = new AtomicReference<>(false);
            buckets.computeIfPresent(key, (k, window) -> {
                if (isExpired(window, now)) {
                    wasRemoved.set(true);
                    return null;
                }
                return window;
            });
            if (wasRemoved.get()) {
                removed++;
            }
        }
        return removed;
    }

    private void enforceMaxCapacity() {
        int overflow = buckets.size() - maxBuckets + 1;
        if (overflow <= 0) {
            return;
        }
        buckets.entrySet().stream()
                .sorted(Comparator.comparing(entry -> entry.getValue().windowStart))
                .limit(overflow)
                .map(Map.Entry::getKey)
                .forEach(buckets::remove);
    }

    private boolean isWindowElapsed(AttemptWindow window, Instant now) {
        if (window.blockedUntil != null) {
            return !now.isBefore(window.blockedUntil);
        }
        return now.isAfter(window.windowStart.plusSeconds(windowSeconds));
    }

    private boolean isExpired(AttemptWindow window, Instant now) {
        if (window.blockedUntil != null) {
            return !now.isBefore(window.blockedUntil);
        }
        return now.isAfter(window.windowStart.plusSeconds(windowSeconds));
    }

    private static final class AttemptWindow {
        private final Instant windowStart;
        private final int attempts;
        private final Instant blockedUntil;

        private AttemptWindow(Instant windowStart, int attempts, Instant blockedUntil) {
            this.windowStart = windowStart;
            this.attempts = attempts;
            this.blockedUntil = blockedUntil;
        }
    }
}
