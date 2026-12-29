package dev.slne.surf.authserver.mojang;

import com.github.benmanes.caffeine.cache.Ticker;
import dev.slne.surf.authserver.AuthServerProperties;
import dev.slne.surf.authserver.MinecraftId;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClient.RequestHeadersSpec;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;

/**
 * Calls Mojang's HTTP APIs and returns the raw JSON bodies.
 *
 * <p>Methods about a single player complete empty when Mojang says that the player does not exist
 * or is not logged in. Every method fails with {@link MojangUnavailableException} when Mojang gave
 * no usable answer.
 *
 * <p>Logins are never held back. A request that Mojang limits is repeated once from another source
 * address, if one is free.
 */
@Component
public class MojangClient {

    private static final Logger log = LoggerFactory.getLogger(MojangClient.class);

    /**
     * authlib gives up reading after 5 seconds.
     */
    private static final Duration ANSWER_DEADLINE = Duration.ofMillis(4500);
    private static final Duration LOGIN_RETRY_DELAY = Duration.ofMillis(400);
    private static final Duration SHORTEST_LOGIN_RETRY = Duration.ofMillis(500);
    private static final Duration DEFAULT_PAUSE = Duration.ofMinutes(1);
    private static final Duration LONGEST_PAUSE = Duration.ofMinutes(10);

    private final AuthServerProperties.Mojang mojang;
    private final MojangRoutes routes;
    private final MeterRegistry meters;

    MojangClient(AuthServerProperties properties, Ticker ticker, MeterRegistry meters) {
        this.mojang = properties.mojang();
        this.routes = new MojangRoutes(mojang, ticker);
        this.meters = meters;
    }

    /**
     * Asks whether the player completed the encryption handshake that produced {@code serverId}.
     *
     * <p>Repeats the request once if it fails early enough. If Mojang limits the request rate, it
     * does so only from another source address.
     */
    public Mono<byte[]> verifyLogin(String username, String serverId, @Nullable String address) {
        var uri = UriComponentsBuilder.fromUri(mojang.sessionUrl())
            .path("/session/minecraft/hasJoined")
            .queryParam("username", "{username}")
            .queryParam("serverId", "{serverId}");
        if (address != null) {
            uri.queryParam("ip", "{address}");
        }

        URI target = uri.encode()
            .buildAndExpand(username, serverId, address)
            .toUri();
        MojangRequest request = client -> client.get().uri(target);

        return Mono.defer(() -> {
            long startedAt = System.nanoTime();

            return exchange(MojangEndpoint.LOGIN, routes.findForLogin(), request, ANSWER_DEADLINE)
                .onErrorResume(
                    MojangUnavailableException.class,
                    error -> retryLogin(request, error, startedAt)
                );
        });
    }

    /**
     * Fetches the signed profile, including the skin.
     */
    public Mono<byte[]> fetchProfile(UUID playerUuid) {
        URI uri = UriComponentsBuilder.fromUri(mojang.sessionUrl())
            .path("/session/minecraft/profile/{id}")
            .queryParam("unsigned", false)
            .build(MinecraftId.format(playerUuid));

        return lookup(MojangEndpoint.PROFILE, client -> client.get().uri(uri));
    }

    public Mono<byte[]> fetchNameByName(String name) {
        URI uri = nameLookup("name/{name}", name);

        return lookup(MojangEndpoint.NAME_BY_NAME, client -> client.get().uri(uri));
    }

    public Mono<byte[]> fetchNameByUuid(UUID playerUuid) {
        URI uri = nameLookup("{id}", MinecraftId.format(playerUuid));

        return lookup(MojangEndpoint.NAME_BY_UUID, client -> client.get().uri(uri));
    }

    public Mono<byte[]> fetchNamesByName(List<String> names) {
        URI uri = nameLookup("bulk/byname");

        return lookup(MojangEndpoint.NAMES_BY_NAME, client -> client.post()
            .uri(uri)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(names));
    }

    public Mono<byte[]> fetchPublicKeys() {
        URI uri = UriComponentsBuilder.fromUri(mojang.servicesUrl())
            .path("/publickeys")
            .build()
            .toUri();

        return fetchDocument(MojangEndpoint.PUBLIC_KEYS, uri);
    }

    public Mono<byte[]> fetchDiscoveryDocument() {
        return fetchDocument(MojangEndpoint.DISCOVERY, mojang.discoveryUrl());
    }

    private Mono<byte[]> retryLogin(
        MojangRequest request,
        MojangUnavailableException error,
        long startedAt
    ) {
        boolean isLimited = error instanceof MojangRateLimitedException;
        Duration delay = isLimited ? Duration.ZERO : LOGIN_RETRY_DELAY;
        if (timeLeft(startedAt).minus(delay).compareTo(SHORTEST_LOGIN_RETRY) < 0) {
            return Mono.error(error);
        }

        Optional<MojangRoute> route = isLimited
            ? routes.findUnpaused(MojangEndpoint.LOGIN)
            : Optional.of(routes.findForLogin());

        return route
            .map(nextRoute -> Mono.delay(delay).then(Mono.defer(() ->
                exchange(MojangEndpoint.LOGIN, nextRoute, request, timeLeft(startedAt)))))
            .orElseGet(() -> Mono.error(error));
    }

    private static Duration timeLeft(long startedAt) {
        return ANSWER_DEADLINE.minusNanos(System.nanoTime() - startedAt);
    }

    private URI nameLookup(String path, Object... variables) {
        return UriComponentsBuilder.fromUri(mojang.servicesUrl())
            .path("/minecraft/profile/lookup/" + path)
            .encode()
            .buildAndExpand(variables)
            .toUri();
    }

    private Mono<byte[]> lookup(MojangEndpoint endpoint, MojangRequest request) {
        return exchangeInTurn(endpoint, request, () -> routes.acquireForLookup(endpoint));
    }

    /**
     * Fetches a document that Mojang serves from a CDN and that does not count as a player lookup.
     */
    private Mono<byte[]> fetchDocument(MojangEndpoint endpoint, URI uri) {
        return exchangeInTurn(
            endpoint,
            client -> client.get().uri(uri),
            () -> routes.findUnpaused(endpoint)
        );
    }

    private Mono<byte[]> exchangeInTurn(
        MojangEndpoint endpoint,
        MojangRequest request,
        Supplier<Optional<MojangRoute>> nextRoute
    ) {
        return Mono.defer(() -> nextRoute.get()
            .map(route -> exchange(endpoint, route, request, ANSWER_DEADLINE)
                .onErrorResume(MojangRateLimitedException.class, error -> nextRoute.get()
                    .map(otherRoute -> exchange(endpoint, otherRoute, request, ANSWER_DEADLINE))
                    .orElseGet(() -> Mono.error(error))))
            .orElseGet(() -> holdBack(endpoint)));
    }

    private Mono<byte[]> holdBack(MojangEndpoint endpoint) {
        meters.counter("authserver.mojang.held.back", "endpoint", endpoint.metricTag()).increment();

        return Mono.error(
            new MojangUnavailableException("Held back a request to protect the Mojang rate limit")
        );
    }

    private Mono<byte[]> exchange(
        MojangEndpoint endpoint,
        MojangRoute route,
        MojangRequest request,
        Duration deadline
    ) {
        return request.prepare(route.clientFor(endpoint))
            .exchangeToMono(response -> readBody(endpoint, route, response))
            .timeout(deadline)
            .doOnSuccess(body -> count(endpoint, route, body != null ? "found" : "missing"))
            .onErrorMap(error -> recordFailure(endpoint, route, error));
    }

    private Mono<byte[]> readBody(
        MojangEndpoint endpoint,
        MojangRoute route,
        ClientResponse response
    ) {
        int status = response.statusCode().value();
        if (status == 200) {
            return response.bodyToMono(byte[].class)
                .switchIfEmpty(Mono.error(() ->
                    new MojangUnavailableException("Mojang sent an empty answer")));
        }

        if (endpoint.isMissingPlayer(status)) {
            return discardBody(response).then(Mono.empty());
        }

        if (status == 429) {
            pause(endpoint, route, response.headers().asHttpHeaders());
            return discardBody(response).then(Mono.error(MojangRateLimitedException::new));
        }

        return discardBody(response).then(Mono.error(() ->
            new MojangUnavailableException("Mojang answered with status " + status)));
    }

    /**
     * Completes even if the connection breaks, because the status alone decides the outcome.
     */
    private static Mono<Void> discardBody(ClientResponse response) {
        return response.releaseBody().onErrorComplete();
    }

    private static void pause(MojangEndpoint endpoint, MojangRoute route, HttpHeaders headers) {
        Duration pause = pauseAfter(headers.getFirst(HttpHeaders.RETRY_AFTER));
        log.warn("Mojang limits {} from {}, avoiding it for {}", endpoint, route.name(), pause);
        route.throttle().pause(endpoint, pause);
    }

    private static Duration pauseAfter(@Nullable String retryAfter) {
        if (retryAfter == null) {
            return DEFAULT_PAUSE;
        }

        try {
            var requested = Duration.ofSeconds(Math.max(1, Long.parseLong(retryAfter.trim())));
            return requested.compareTo(LONGEST_PAUSE) > 0 ? LONGEST_PAUSE : requested;
        } catch (NumberFormatException _) {
            return DEFAULT_PAUSE;
        }
    }

    private MojangUnavailableException recordFailure(
        MojangEndpoint endpoint,
        MojangRoute route,
        Throwable error
    ) {
        count(endpoint, route, switch (error) {
            case MojangRateLimitedException _ -> "rate_limited";
            case TimeoutException _ -> "timed_out";
            default -> "failed";
        });
        log.warn("Mojang request {} from {} failed: {}", endpoint, route.name(), error.toString());

        return error instanceof MojangUnavailableException unavailable
            ? unavailable
            : new MojangUnavailableException("Failed to get an answer from Mojang", error);
    }

    private void count(MojangEndpoint endpoint, MojangRoute route, String outcome) {
        meters.counter(
            "authserver.mojang.requests",
            "endpoint", endpoint.metricTag(),
            "outcome", outcome,
            "source", route.name()
        ).increment();
    }

    /**
     * Prepares the same request for the client of any route.
     */
    @FunctionalInterface
    private interface MojangRequest {

        RequestHeadersSpec<?> prepare(WebClient client);
    }
}
