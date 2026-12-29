package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.slne.surf.authserver.mojang.MojangUnavailableException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Covers the interleavings that HTTP requests cannot produce reliably.
 */
class StaleTolerantCacheTest {

    private final FakeTicker ticker = new FakeTicker();
    private final StaleTolerantCache<String, String> cache = new StaleTolerantCache<>(
        new AuthServerProperties.ProfileCache(Duration.ofMinutes(30), Duration.ofHours(24), 100),
        ticker
    );
    private final AtomicInteger loads = new AtomicInteger();

    @Test
    void callersThatArriveDuringALoadShareIt() {
        var answer = Sinks.<String>one();
        var first = cache.get("key", _ -> countedLoad(answer)).toFuture();
        var second = cache.get("key", _ -> countedLoad(answer)).toFuture();

        answer.tryEmitValue("value");

        assertThat(first).isCompletedWithValue("value");
        assertThat(second).isCompletedWithValue("value");
        assertThat(loads).hasValue(1);
    }

    @Test
    void aCallerThatDisconnectsDoesNotCancelTheLoadForOthers() {
        var answer = Sinks.<String>one();
        var disconnecting = cache.get("key", _ -> countedLoad(answer)).subscribe();
        var waiting = cache.get("key", _ -> countedLoad(answer)).toFuture();

        disconnecting.dispose();
        answer.tryEmitValue("value");

        assertThat(waiting).isCompletedWithValue("value");
    }

    @Test
    void aBulkLoadAsksOnlyForKeysThatNobodyIsLoading() {
        var answer = Sinks.<String>one();
        var bulkAnswer = Sinks.<Map<String, String>>one();
        var bulkKeys = new ArrayList<String>();
        cache.get("a", _ -> countedLoad(answer)).subscribe();

        var bulk = cache.getAll(List.of("a", "b"), keys -> {
            bulkKeys.addAll(keys);
            return bulkAnswer.asMono();
        }).toFuture();
        var single = cache.get("b", _ -> Mono.error(new AssertionError())).toFuture();
        answer.tryEmitValue("1");
        bulkAnswer.tryEmitValue(Map.of("b", "2"));

        assertThat(bulk).isCompletedWithValue(Map.of("a", "1", "b", "2"));
        assertThat(single).isCompletedWithValue("2");
        assertThat(bulkKeys).containsExactly("b");
    }

    @Test
    void aSlowLoadDoesNotOverwriteANewerValue() {
        var answer = Sinks.<String>one();
        cache.get("key", _ -> countedLoad(answer)).subscribe();
        cache.put("key", "newer");

        ticker.advance(Duration.ofMillis(50));
        answer.tryEmitValue("older");

        String cached = cache.get("key", _ -> Mono.error(new AssertionError())).block();
        assertThat(cached).isEqualTo("newer");
    }

    @Test
    void aFailedLoadIsNotRemembered() {
        assertThatThrownBy(() -> cache.get("key", _ -> unavailable()).block())
            .isInstanceOf(MojangUnavailableException.class);

        assertThat(cache.get("key", _ -> Mono.just("value")).block()).isEqualTo("value");
    }

    @Test
    void aWaitingCallerCanRetryAFailedLoadAtOnce() {
        var failingAnswer = Sinks.<String>one();
        var answers = new ArrayDeque<>(List.of(failingAnswer.asMono(), Mono.just("value")));

        var caller = cache.get("key", _ -> answers.remove()).retry(1).toFuture();
        failingAnswer.tryEmitError(new MojangUnavailableException("down"));

        assertThat(caller).isCompletedWithValue("value");
    }

    @Test
    void aFailedReloadDoesNotExtendTheLifeOfAStaleValue() {
        cache.put("key", "value");
        ticker.advance(Duration.ofHours(23));
        assertThat(cache.get("key", _ -> unavailable()).block()).isEqualTo("value");

        ticker.advance(Duration.ofHours(2));

        assertThatThrownBy(() -> cache.get("key", _ -> unavailable()).block())
            .isInstanceOf(MojangUnavailableException.class);
    }

    @Test
    void anExceptionThrownByTheLoaderDoesNotBlockTheKey() {
        assertThatThrownBy(() -> cache.get("key", _ -> {
            throw new IllegalStateException("broken loader");
        }).block()).isInstanceOf(IllegalStateException.class);

        assertThat(cache.get("key", _ -> Mono.just("value")).block()).isEqualTo("value");
    }

    private Mono<String> countedLoad(Sinks.One<String> answer) {
        loads.incrementAndGet();
        return answer.asMono();
    }

    private static Mono<String> unavailable() {
        return Mono.error(new MojangUnavailableException("down"));
    }
}
