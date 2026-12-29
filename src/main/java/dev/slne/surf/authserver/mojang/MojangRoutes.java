package dev.slne.surf.authserver.mojang;

import com.github.benmanes.caffeine.cache.Ticker;
import dev.slne.surf.authserver.AuthServerProperties;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Picks the source address for each request, in turn.
 *
 * <p>Thread-safe.
 */
final class MojangRoutes {

    private final List<MojangRoute> routes;
    private final AtomicInteger nextStart = new AtomicInteger();

    MojangRoutes(AuthServerProperties.Mojang settings, Ticker ticker) {
        int lookupsPerMinute = settings.lookupsPerMinute();

        this.routes = settings.sourceAddresses().isEmpty()
            ? List.of(MojangRoute.from(null, lookupsPerMinute, ticker))
            : settings.sourceAddresses().stream()
                .map(address -> MojangRoute.from(address, lookupsPerMinute, ticker))
                .toList();
    }

    /**
     * Returns a route whose lookup budget covers one more request, and takes that request from it.
     */
    Optional<MojangRoute> acquireForLookup(MojangEndpoint endpoint) {
        return inTurn(unpausedRoutes(endpoint))
            .filter(route -> route.throttle().tryAcquireLookup(endpoint))
            .findFirst();
    }

    Optional<MojangRoute> findUnpaused(MojangEndpoint endpoint) {
        return inTurn(unpausedRoutes(endpoint)).findFirst();
    }

    /**
     * Prefers a route that Mojang does not limit, but always returns one.
     */
    MojangRoute findForLogin() {
        return findUnpaused(MojangEndpoint.LOGIN)
            .orElseGet(() -> inTurn(routes).findFirst().orElseThrow());
    }

    private List<MojangRoute> unpausedRoutes(MojangEndpoint endpoint) {
        return routes.stream()
            .filter(route -> !route.throttle().isPaused(endpoint))
            .toList();
    }

    /**
     * Rotates over the candidates only, so that a paused route does not burden its neighbor.
     */
    private Stream<MojangRoute> inTurn(List<MojangRoute> candidates) {
        if (candidates.isEmpty()) {
            return Stream.empty();
        }

        int start = Math.floorMod(nextStart.getAndIncrement(), candidates.size());

        return IntStream.range(0, candidates.size())
            .mapToObj(offset -> candidates.get((start + offset) % candidates.size()));
    }
}
