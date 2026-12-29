package dev.slne.surf.authserver.mojang;

import com.github.benmanes.caffeine.cache.Ticker;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;

/**
 * Decides whether a request may go to Mojang.
 *
 * <p>An endpoint that answered 429 is closed until its pause ends. Player lookups also share one
 * token bucket that holds half a minute's worth of requests. Two minutes therefore see at most 2.5
 * times the configured rate, even after an idle phase.
 *
 * <p>Thread-safe.
 */
final class RequestThrottle {

    private static final long NANOS_PER_MINUTE = Duration.ofMinutes(1).toNanos();
    private static final int BURST_DIVISOR = 2;

    private final Ticker ticker;
    private final double tokensPerNano;
    private final double capacity;
    private final Map<MojangEndpoint, Long> pausedUntil = new EnumMap<>(MojangEndpoint.class);
    private double tokens;
    private long refilledAt;

    RequestThrottle(int lookupsPerMinute, Ticker ticker) {
        if (lookupsPerMinute < 1) {
            throw new IllegalArgumentException(
                "lookupsPerMinute must be positive: " + lookupsPerMinute
            );
        }

        this.ticker = ticker;
        this.tokensPerNano = (double) lookupsPerMinute / NANOS_PER_MINUTE;
        this.capacity = Math.max(1, lookupsPerMinute / BURST_DIVISOR);
        this.tokens = capacity;
        this.refilledAt = ticker.read();
    }

    synchronized boolean isPaused(MojangEndpoint endpoint) {
        Long end = pausedUntil.get(endpoint);

        return end != null && ticker.read() - end < 0;
    }

    /**
     * Takes one request from the lookup budget. Fails if the endpoint is paused or the budget is
     * spent.
     */
    synchronized boolean tryAcquireLookup(MojangEndpoint endpoint) {
        if (isPaused(endpoint)) {
            return false;
        }

        refill();
        if (tokens < 1) {
            return false;
        }

        tokens--;
        return true;
    }

    /**
     * Closes an endpoint. A pause that already lasts longer stays in place.
     */
    synchronized void pause(MojangEndpoint endpoint, Duration duration) {
        long newEnd = ticker.read() + duration.toNanos();
        Long currentEnd = pausedUntil.get(endpoint);

        if (currentEnd == null || newEnd - currentEnd > 0) {
            pausedUntil.put(endpoint, newEnd);
        }
    }

    private void refill() {
        long now = ticker.read();
        tokens = Math.min(capacity, tokens + (now - refilledAt) * tokensPerNano);
        refilledAt = now;
    }
}
