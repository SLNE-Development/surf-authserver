package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec;

class NameLookupTest extends AuthServerTest {

    private static final String BY_NAME = "/minecraft/profile/lookup/name/";
    private static final String BULK = "/minecraft/profile/lookup/bulk/byname";
    private static final String JEB = """
        {"id":"853c80ef3c3749fdaa49938b674adae6","name":"jeb_"}""";

    @Test
    void findsAPlayerByNameInAnyCase() {
        mojang.answer(BY_NAME + "notch", Reply.json(NOTCH_NAME_AND_ID));

        get(BY_NAME + "NOTCH").expectStatus().isOk().expectBody().json(NOTCH_NAME_AND_ID);
        get(BY_NAME + "notch").expectStatus().isOk();

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void answersUnderTheOlderPathsOfTheMojangApiToo() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));
        get(NOTCH_LOGIN).expectStatus().isOk();

        get("/users/profiles/minecraft/Notch").expectBody().json(NOTCH_NAME_AND_ID);
        get("/user/profile/" + NOTCH_ID).expectBody().json(NOTCH_NAME_AND_ID);
        client.post().uri("/profiles/minecraft").bodyValue(List.of("Notch")).exchange()
            .expectBody().json("[" + NOTCH_NAME_AND_ID + "]");

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void reportsAnUnknownNameAsNotFound() {
        mojang.answer(BY_NAME + "nobody", Reply.status(404));

        get(BY_NAME + "nobody").expectStatus().isNotFound();
    }

    /**
     * Minestom fails with a NullPointerException on a 404 without a body.
     */
    @Test
    void explainsAMissingPlayerInMojangsErrorFormat() {
        mojang.answer(BY_NAME + "nobody", Reply.status(404));

        get(BY_NAME + "nobody")
            .expectBody().jsonPath("$.errorMessage").isNotEmpty();
        get("/minecraft/profile/lookup/b50ad385829d2141a2167e7d7539ba7f")
            .expectBody().jsonPath("$.errorMessage").isNotEmpty();
    }

    @Test
    void doesNotTakeARefusalForAnUnknownName() {
        mojang.answer(BY_NAME + "notch", Reply.status(403), Reply.json(NOTCH_NAME_AND_ID));

        get(BY_NAME + "notch").expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        get(BY_NAME + "notch").expectStatus().isOk();
    }

    @Test
    void doesNotForwardAnImpossibleName() {
        get(BY_NAME + "way_too_long_for_a_name").expectStatus().isBadRequest();

        assertThat(mojang.requestCount()).isZero();
    }

    @Test
    void bulkLookupAsksOnlyForNamesItDoesNotKnow() {
        mojang.answer(BY_NAME + "notch", Reply.json(NOTCH_NAME_AND_ID));
        mojang.answer(BULK, Reply.json("[" + JEB + "]"));
        get(BY_NAME + "notch").expectStatus().isOk();

        post(List.of("Notch", "jeb_", "nobody"))
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.length()").isEqualTo(2)
            .jsonPath("$[?(@.name == 'Notch')]").exists()
            .jsonPath("$[?(@.name == 'jeb_')]").exists();

        assertThat(mojang.requestsTo(BULK))
            .singleElement()
            .extracting(FakeMojang.Request::body)
            .isEqualTo("[\"jeb_\",\"nobody\"]");
    }

    @Test
    void bulkLookupRemembersMissingNames() {
        mojang.answer(BULK, Reply.json("[" + JEB + "]"));
        post(List.of("jeb_", "nobody")).expectStatus().isOk();

        get(BY_NAME + "jeb_").expectStatus().isOk();
        get(BY_NAME + "nobody").expectStatus().isNotFound();

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void bulkLookupFailsRatherThanHidingAnUnresolvedName() {
        mojang.answer(BY_NAME + "notch", Reply.json(NOTCH_NAME_AND_ID));
        mojang.answer(BULK, Reply.status(500));
        get(BY_NAME + "notch").expectStatus().isOk();

        post(List.of("notch", "jeb_")).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "[{\"id\":\"853c80ef3c3749fdaa49938b674adae6\"}]",
        "[{\"id\":\"1\",\"name\":\"jeb_\"}]",
        "null",
    })
    void bulkLookupFailsWhenMojangSendsNonsense(String body) {
        mojang.answer(BULK, Reply.json(body));

        post(List.of("jeb_")).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void bulkLookupUsesOldNamesWhileMojangIsUnavailable() {
        mojang.answer(BULK, Reply.json("[" + JEB + "]"), Reply.status(500));
        post(List.of("jeb_")).expectStatus().isOk();

        ticker.advance(Duration.ofHours(1));

        post(List.of("jeb_")).expectStatus().isOk().expectBody().json("[" + JEB + "]");
    }

    @Test
    void bulkLookupRejectsAMalformedRequest() {
        post(Collections.nCopies(11, "Notch")).expectStatus().isBadRequest();
        post(List.of()).expectStatus().isBadRequest();
        post(Collections.singletonList(null)).expectStatus().isBadRequest();

        assertThat(mojang.requestCount()).isZero();
    }

    private ResponseSpec post(List<String> names) {
        return client.post().uri(BULK).bodyValue(names).exchange();
    }
}
