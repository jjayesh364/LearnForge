package com.assessment.platform.ai;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Bounded in-memory sliding-window rate limiter protecting AI generation endpoints from quota exhaustion.
 */
@Component
public class AiRateLimiter {

    private final int maxRequests;
    private final long windowSeconds;
    private final long cooldownSeconds;
    private final int maxBuckets;
    private final Clock clock;
    private final ConcurrentHashMap<String, RequestWindow> buckets = new ConcurrentHashMap<>();

    @Autowired
    public AiRateLimiter(AiProviderProperties properties) {
        this(
                properties.getRateLimit().getMaxRequests(),
                properties.getRateLimit().getWindowSeconds(),
                properties.getRateLimit().getCooldownSeconds(),
                properties.getRateLimit().getMaxBuckets(),
                Clock.systemUTC());
    }

    public AiRateLimiter(
            int maxRequests,
            long windowSeconds,
            long cooldownSeconds,
            int maxBuckets,
            Clock clock) {
        this.maxRequests = Math.max(1, maxRequests);
        this.windowSeconds = Math.max(1L, windowSeconds);
        this.cooldownSeconds = Math.max(1L, cooldownSeconds);
        this.maxBuckets = Math.max(16, maxBuckets);
        this.clock = clock;
    }

    public void checkAndConsume(UUID actorUserId, String ipAddress) {
        String key = "ai:" + (actorUserId != null ? actorUserId : "anon") + ":" + (ipAddress == null ? "unknown" : ipAddress);
        Instant now = clock.instant();
        if (!buckets.containsKey(key) && buckets.size() >= maxBuckets) {
            evictExpired(now);
            enforceCapacity();
        }
        AtomicReference<Long> retryAfter = new AtomicReference<>(null);
        buckets.compute(key, (k, existing) -> {
            if (existing == null || isWindowExpired(existing, now)) {
                int count = 1;
                Instant blocked = count > maxRequests ? now.plusSeconds(cooldownSeconds) : null;
                if (blocked != null) {
                    retryAfter.set(cooldownSeconds);
                }
                return new RequestWindow(now, count, blocked);
            }
            if (existing.blockedUntil != null && now.isBefore(existing.blockedUntil)) {
                retryAfter.set(Math.max(1L, existing.blockedUntil.getEpochSecond() - now.getEpochSecond()));
                return existing;
            }
            int nextCount = existing.count + 1;
            if (nextCount > maxRequests) {
                Instant blocked = now.plusSeconds(cooldownSeconds);
                retryAfter.set(cooldownSeconds);
                return new RequestWindow(existing.windowStart, nextCount, blocked);
            }
            return new RequestWindow(existing.windowStart, nextCount, null);
        });
        if (retryAfter.get() != null) {
            throw new AiRateLimitExceededException(
                    "AI generation rate limit exceeded. Please wait before retrying.",
                    retryAfter.get());
        }
    }

    public void clearAll() {
        buckets.clear();
    }

    @Scheduled(fixedDelayString = "${app.ai.rate-limit.cleanup-interval-ms:60000}")
    public void cleanupExpired() {
        evictExpired(clock.instant());
    }

    private void evictExpired(Instant now) {
        buckets.entrySet().removeIf(entry -> isBucketExpired(entry.getValue(), now));
    }

    private void enforceCapacity() {
        if (buckets.size() < maxBuckets) {
            return;
        }
        int excess = buckets.size() - maxBuckets + 1;
        buckets.entrySet().stream()
                .sorted(Comparator.comparing(e -> e.getValue().windowStart))
                .limit(excess)
                .map(Map.Entry::getKey)
                .toList()
                .forEach(buckets::remove);
    }

    private boolean isWindowExpired(RequestWindow w, Instant now) {
        if (w.blockedUntil != null && now.isBefore(w.blockedUntil)) {
            return false;
        }
        return !now.isBefore(w.windowStart.plusSeconds(windowSeconds));
    }

    private boolean isBucketExpired(RequestWindow w, Instant now) {
        if (w.blockedUntil != null) {
            return !now.isBefore(w.blockedUntil);
        }
        return !now.isBefore(w.windowStart.plusSeconds(windowSeconds));
    }

    private record RequestWindow(Instant windowStart, int count, Instant blockedUntil) {
    }
}
