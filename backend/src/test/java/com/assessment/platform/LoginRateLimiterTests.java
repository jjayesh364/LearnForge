package com.assessment.platform;

import static org.assertj.core.api.Assertions.assertThat;

import com.assessment.platform.security.LoginRateLimiter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class LoginRateLimiterTests {

    private static class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(now -> now.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }

    @Test
    void blocksAfterMaxAttemptsAndEvictsExpiredEntries() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(3, 60, 120, 64, clock);

        limiter.recordFailure("ip:1.1.1.1:/api/v1/auth/activate");
        limiter.recordFailure("ip:1.1.1.1:/api/v1/auth/activate");
        assertThat(limiter.isBlocked("ip:1.1.1.1:/api/v1/auth/activate")).isFalse();

        limiter.recordFailure("ip:1.1.1.1:/api/v1/auth/activate");
        assertThat(limiter.isBlocked("ip:1.1.1.1:/api/v1/auth/activate")).isTrue();
        assertThat(limiter.remainingBlockSeconds("ip:1.1.1.1:/api/v1/auth/activate")).isEqualTo(120L);

        // Unlocked transient entry also expires after windowSeconds
        limiter.recordFailure("ip:2.2.2.2:/api/v1/auth/login");
        assertThat(limiter.size()).isEqualTo(2);

        clock.advanceSeconds(61);
        int evictedAfterWindow = limiter.evictExpiredNow();
        assertThat(evictedAfterWindow).isEqualTo(1);
        assertThat(limiter.size()).isEqualTo(1);
        assertThat(limiter.isBlocked("ip:1.1.1.1:/api/v1/auth/activate")).isTrue();

        clock.advanceSeconds(60);
        assertThat(limiter.isBlocked("ip:1.1.1.1:/api/v1/auth/activate")).isFalse();
        assertThat(limiter.size()).isZero();
    }

    @Test
    void enforcesMaxBucketCapacityUnderFlood() {
        MutableClock clock = new MutableClock(Instant.parse("2026-01-01T00:00:00Z"));
        LoginRateLimiter limiter = new LoginRateLimiter(5, 60, 300, 16, clock);

        for (int i = 0; i < 40; i++) {
            limiter.recordFailure("ip:192.0.2." + i + ":/api/v1/auth/login");
        }

        assertThat(limiter.size()).isLessThanOrEqualTo(16);
    }
}
