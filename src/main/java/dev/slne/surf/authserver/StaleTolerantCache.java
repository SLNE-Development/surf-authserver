package dev.slne.surf.authserver;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import com.github.benmanes.caffeine.cache.Ticker;
import dev.slne.surf.authserver.mojang.MojangUnavailableException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Remembers answers from Mojang and falls back to old ones while Mojang is unavailable.
 *
 * <p>An entry is fresh for {@code freshFor}. After that the next caller waits for a reload; if the
 * reload fails with {@link MojangUnavailableException}, the old value is served until it is
 * {@code staleFor} old. A failed reload never extends an entry's life. A missing value is kept for
 * {@link #MISSING_FOR} and is never served stale.
 *
 * <p>Concurrent callers share the load of a key. The load runs on when callers disconnect.
 *
 * <p>Thread-safe.
 */
public final class StaleTolerantCache<K, V> {

    private static final Duration MISSING_FOR = Duration.ofMinutes(5);

    private final Ticker ticker;
    private final long freshForNanos;
    private final Cache<K, Entry<V>> entries;
    private final ConcurrentMap<K, CompletableFuture<Optional<V>>> runningLoads =
        new ConcurrentHashMap<>();

    public StaleTolerantCache(AuthServerProperties.ProfileCache settings, Ticker ticker) {
        this.ticker = ticker;
        this.freshForNanos = settings.freshFor().toNanos();
        this.entries = Caffeine.newBuilder()
            .ticker(ticker)
            .executor(Runnable::run)
            .maximumSize(settings.maximumSize())
            .expireAfter(Expiry.writing((K _, Entry<V> entry) ->
                entry.value().isPresent() ? settings.staleFor() : MISSING_FOR))
            .build();
    }

    /**
     * Returns the value for {@code key}, or completes empty if Mojang does not know it.
     *
     * @param loader must complete empty for a missing value and must terminate on its own
     */
    public Mono<V> get(K key, Function<K, Mono<V>> loader) {
        return Mono.defer(() -> {
            Entry<V> entry = freshEntry(key);
            if (entry != null) {
                return Mono.justOrEmpty(entry.value());
            }

            return getAll(List.of(key), _ -> loader.apply(key).map(value -> Map.of(key, value)))
                .mapNotNull(values -> values.get(key));
        });
    }

    /**
     * Returns the values of all {@code keys} that Mojang knows.
     *
     * <p>Fails if a key can be neither loaded nor served stale, so an absent key always means a
     * missing value.
     *
     * @param keys must not contain duplicates
     * @param loader gets the keys that nobody is loading yet and returns the values it found; must
     *     terminate on its own
     */
    public Mono<Map<K, V>> getAll(Collection<K> keys, Function<List<K>, Mono<Map<K, V>>> loader) {
        return Mono.defer(() -> {
            var answers = new HashMap<K, CompletableFuture<Optional<V>>>();
            var claimedLoads = new HashMap<K, CompletableFuture<Optional<V>>>();
            for (K key : keys) {
                answers.put(key, findOrClaim(key, claimedLoads));
            }

            if (!claimedLoads.isEmpty()) {
                load(claimedLoads, loader);
            }

            return Flux.fromIterable(answers.entrySet())
                .flatMap(answer -> valueOrStale(answer.getKey(), answer.getValue())
                    .map(value -> Map.entry(answer.getKey(), value)))
                .collectMap(Map.Entry::getKey, Map.Entry::getValue);
        });
    }

    /**
     * Returns the value if it is fresh, without loading it.
     */
    public Optional<V> getFresh(K key) {
        Entry<V> entry = freshEntry(key);

        return entry != null ? entry.value() : Optional.empty();
    }

    public void put(K key, V value) {
        entries.put(key, new Entry<>(Optional.of(value), ticker.read()));
    }

    /**
     * Returns the answer that exists or is under way. Otherwise registers a new load and adds it to
     * {@code claimedLoads}; the caller has to start it.
     *
     * <p>A load leaves {@link #runningLoads} before its future completes, so that a caller who
     * retries at once starts a new load.
     */
    private CompletableFuture<Optional<V>> findOrClaim(
        K key,
        Map<K, CompletableFuture<Optional<V>>> claimedLoads
    ) {
        Entry<V> entry = freshEntry(key);
        if (entry != null) {
            return CompletableFuture.completedFuture(entry.value());
        }

        var newLoad = new CompletableFuture<Optional<V>>();
        CompletableFuture<Optional<V>> runningLoad = runningLoads.putIfAbsent(key, newLoad);
        if (runningLoad != null) {
            return runningLoad;
        }

        // Another load may have stored its value and finished since the first look.
        Entry<V> storedEntry = freshEntry(key);
        if (storedEntry != null) {
            runningLoads.remove(key);
            newLoad.complete(storedEntry.value());
        } else {
            claimedLoads.put(key, newLoad);
        }

        return newLoad;
    }

    private void load(
        Map<K, CompletableFuture<Optional<V>>> claimedLoads,
        Function<List<K>, Mono<Map<K, V>>> loader
    ) {
        long startedAt = ticker.read();

        Mono.defer(() -> loader.apply(new ArrayList<>(claimedLoads.keySet())))
            .defaultIfEmpty(Map.of())
            .subscribe(
                values -> claimedLoads.forEach((key, load) -> {
                    var value = Optional.ofNullable(values.get(key));
                    storeUnlessOutdated(key, value, startedAt);
                    runningLoads.remove(key);
                    load.complete(value);
                }),
                error -> claimedLoads.forEach((key, load) -> {
                    runningLoads.remove(key, load);
                    load.completeExceptionally(error);
                })
            );
    }

    /**
     * Keeps an entry that {@link #put} wrote while the load was running.
     */
    private void storeUnlessOutdated(K key, Optional<V> value, long startedAt) {
        var loaded = new Entry<>(value, ticker.read());

        entries.asMap().merge(
            key,
            loaded,
            (current, _) -> current.loadedAt() - startedAt >= 0 ? current : loaded
        );
    }

    private Mono<V> valueOrStale(K key, CompletableFuture<Optional<V>> answer) {
        return Mono.fromFuture(answer, true)
            .onErrorResume(MojangUnavailableException.class, error -> {
                Entry<V> entry = entries.getIfPresent(key);
                return entry != null ? Mono.just(entry.value()) : Mono.error(error);
            })
            .flatMap(Mono::justOrEmpty);
    }

    private @Nullable Entry<V> freshEntry(K key) {
        Entry<V> entry = entries.getIfPresent(key);
        if (entry == null) {
            return null;
        }

        boolean isFresh = entry.value().isEmpty()
            || ticker.read() - entry.loadedAt() < freshForNanos;

        return isFresh ? entry : null;
    }

    private record Entry<V>(Optional<V> value, long loadedAt) {
    }
}
