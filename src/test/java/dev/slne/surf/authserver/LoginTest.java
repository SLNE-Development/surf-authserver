package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

class LoginTest extends AuthServerTest {

    @Autowired
    private MeterRegistry meters;

    @Test
    void acceptsAPlayerMojangConfirms() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));

        get(NOTCH_LOGIN)
            .expectStatus().isOk()
            .expectHeader().contentType("application/json")
            .expectBody(String.class).isEqualTo(NOTCH_PROFILE);
    }

    @Test
    void rejectsAPlayerMojangDoesNotConfirm() {
        mojang.answer(NOTCH_LOGIN, Reply.status(204));

        get(NOTCH_LOGIN).expectStatus().isNoContent();
    }

    @Test
    void asksMojangAgainForEveryLogin() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE), Reply.status(204));

        get(NOTCH_LOGIN).expectStatus().isOk();
        get(NOTCH_LOGIN).expectStatus().isNoContent();
    }

    @Test
    void passesThePlayerAddressToMojang() {
        String loginWithAddress = NOTCH_LOGIN + "&ip=203.0.113.7";
        mojang.answer(loginWithAddress, Reply.json(NOTCH_PROFILE));

        get(loginWithAddress).expectStatus().isOk();
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500, 503})
    void retriesALoginMojangCouldNotAnswer(int status) {
        mojang.answer(NOTCH_LOGIN, Reply.status(status), Reply.json(NOTCH_PROFILE));

        get(NOTCH_LOGIN).expectStatus().isOk();
    }

    @ParameterizedTest
    @ValueSource(ints = {403, 404, 500})
    void reportsMojangAsUnavailableInsteadOfRejectingThePlayer(int status) {
        mojang.answer(NOTCH_LOGIN, Reply.status(status));

        get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(mojang.requestsTo(NOTCH_LOGIN)).hasSize(2);
    }

    @Test
    void doesNotRepeatALoginThatMojangLimits() {
        mojang.answer(NOTCH_LOGIN, Reply.status(429));

        get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(mojang.requestsTo(NOTCH_LOGIN)).hasSize(1);
    }

    /**
     * authlib reads the status only if the body is valid JSON. For any other body it reports an
     * invalid session.
     */
    @Test
    void sendsAnErrorBodyThatAuthlibCanRead() {
        mojang.answer(NOTCH_LOGIN, Reply.status(500));

        client.get().uri(NOTCH_LOGIN)
            .header("Accept", "text/html, image/gif, image/jpeg, */*; q=0.2")
            .exchange()
            .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
            .expectHeader().contentTypeCompatibleWith("application/json")
            .expectBody().jsonPath("$.errorMessage").isNotEmpty();
    }

    @Test
    void failsClosedWhenMojangConfirmsADifferentPlayer() {
        mojang.answer(NOTCH_LOGIN, profileOf(NOTCH_ID, "Herobrine"));

        get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "null", "<html></html>", "{\"id\":\"1\",\"name\":\"Notch\"}"})
    void failsClosedWhenMojangSendsNonsense(String body) {
        mojang.answer(NOTCH_LOGIN, Reply.json(body));

        get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void answersBeforeTheGameServerGivesUp() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE).after(Duration.ofSeconds(6)));
        double timeoutsBefore = timedOutLogins();
        long start = System.nanoTime();

        get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
        assertThat(timedOutLogins()).isEqualTo(timeoutsBefore + 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "-7c9d5b0088d8f19c133e1fa9b0f5e2b1a4c3d2e1",
        "0123456789ABCDEFGHIJKLMNOPQRSTUV01234567",
        "0123456789abcdefghijklmnopqrstuv01234567"
    })
    void forwardsTheServerIdsOfAllClientVersions(String serverId) {
        String login = "/session/minecraft/hasJoined?username=Notch&serverId=" + serverId;
        mojang.answer(login, Reply.json(NOTCH_PROFILE));

        get(login).expectStatus().isOk();
    }

    @Test
    void doesNotForwardAnImpossibleLogin() {
        get("/session/minecraft/hasJoined?username=way_too_long_for_a_name&serverId=1a2b3c")
            .expectStatus().isBadRequest();
        get("/session/minecraft/hasJoined?username=Notch&serverId=not.an.id")
            .expectStatus().isBadRequest();

        assertThat(mojang.requestCount()).isZero();
    }

    @Test
    void escapesSpecialCharactersInLegacyNames() {
        String login = "/session/minecraft/hasJoined?username=a%26b%2B&serverId=1a2b3c";
        mojang.answer(login, Reply.status(204));

        client.get()
            .uri(builder -> builder.path("/session/minecraft/hasJoined")
                .queryParam("username", "{name}")
                .queryParam("serverId", "1a2b3c")
                .build("a&b+"))
            .exchange()
            .expectStatus().isNoContent();
    }

    private double timedOutLogins() {
        return meters.counter(
            "authserver.mojang.requests",
            "endpoint", "login",
            "outcome", "timed_out",
            "source", "default"
        ).count();
    }
}
