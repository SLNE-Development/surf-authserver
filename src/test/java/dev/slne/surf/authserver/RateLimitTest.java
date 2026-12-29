package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "authserver.mojang.lookups-per-minute=20")
class RateLimitTest extends AuthServerTest {

    private static final int BURST = 10;

    @Test
    void stopsAskingAfterMojangLimitedIt() {
        String first = unknownProfile(Reply.rateLimited(Duration.ofSeconds(90)));
        String second = unknownProfile(Reply.status(204));
        assertThat(statusOf(first)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        ticker.advance(Duration.ofSeconds(89));
        assertThat(statusOf(second)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(mojang.requestsTo(second)).isEmpty();

        ticker.advance(Duration.ofSeconds(2));
        assertThat(statusOf(second)).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @ParameterizedTest
    @CsvSource({",60", "soon,60", "0,1", "86400,600"})
    void choosesASensiblePauseWhenMojangDoesNot(@Nullable String retryAfter, int pauseSeconds) {
        String limited = unknownProfile(Reply.rateLimited(retryAfter));
        String next = unknownProfile(Reply.status(204));
        assertThat(statusOf(limited)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        ticker.advance(Duration.ofSeconds(pauseSeconds).minusMillis(1));
        assertThat(statusOf(next)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        ticker.advance(Duration.ofMillis(1));
        assertThat(statusOf(next)).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void servesOldProfilesDuringThePause() {
        mojang.answer(
            profileUri(NOTCH_ID),
            Reply.json(NOTCH_PROFILE),
            Reply.rateLimited(Duration.ofMinutes(5))
        );
        assertThat(statusOf(profileUri(NOTCH_ID))).isEqualTo(HttpStatus.OK);
        ticker.advance(Duration.ofHours(1));

        assertThat(statusOf(profileUri(NOTCH_ID))).isEqualTo(HttpStatus.OK);
        assertThat(statusOf(profileUri(NOTCH_ID))).isEqualTo(HttpStatus.OK);
        assertThat(mojang.requestCount()).isEqualTo(2);
    }

    @Test
    void holdsBackLookupsBeforeMojangLimitsThem() {
        for (int i = 0; i < BURST; i++) {
            String profile = unknownProfile(Reply.status(204));
            assertThat(statusOf(profile)).isEqualTo(HttpStatus.NO_CONTENT);
        }

        String heldBack = unknownProfile(Reply.status(204));
        assertThat(statusOf(heldBack)).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        ticker.advance(Duration.ofSeconds(4));
        assertThat(statusOf(heldBack)).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void neverHoldsBackALogin() {
        assertThat(statusOf(unknownProfile(Reply.rateLimited(Duration.ofMinutes(5)))))
            .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));

        for (int i = 0; i < 2 * BURST; i++) {
            assertThat(statusOf(NOTCH_LOGIN)).isEqualTo(HttpStatus.OK);
        }
    }

    private static String unknownProfile(Reply reply) {
        String uri = profileUri(MinecraftId.format(UUID.randomUUID()));
        mojang.answer(uri, reply);
        return uri;
    }

    private HttpStatusCode statusOf(String uri) {
        return client.get().uri(uri).exchange()
            .expectBody().returnResult()
            .getStatus();
    }
}
