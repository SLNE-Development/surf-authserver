package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ProfileTest extends AuthServerTest {

    private static final String NOTCH_PROFILE_URI = profileUri(NOTCH_ID);

    @Test
    void servesTheSignedProfileExactlyAsMojangSentIt() {
        mojang.answer(NOTCH_PROFILE_URI, Reply.json(NOTCH_PROFILE));

        get(NOTCH_PROFILE_URI)
            .expectStatus().isOk()
            .expectHeader().contentType("application/json")
            .expectBody(String.class).isEqualTo(NOTCH_PROFILE);
    }

    @Test
    void asksMojangOnceForAllServers() {
        mojang.answer(NOTCH_PROFILE_URI, Reply.json(NOTCH_PROFILE));

        get(NOTCH_PROFILE_URI).expectStatus().isOk();
        get("/session/minecraft/profile/" + NOTCH_ID + "?unsigned=true").expectStatus().isOk();
        get("/session/minecraft/profile/069a79f4-44e9-4726-a5be-fca90e38aaf5")
            .expectStatus().isOk();

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void refreshesAProfileAfterThirtyMinutes() {
        mojang.answer(NOTCH_PROFILE_URI, Reply.json(NOTCH_PROFILE), profileOf(NOTCH_ID, "Renamed"));
        get(NOTCH_PROFILE_URI).expectStatus().isOk();

        ticker.advance(Duration.ofMinutes(31));

        get(NOTCH_PROFILE_URI).expectBody().jsonPath("$.name").isEqualTo("Renamed");
    }

    @Test
    void servesAnOldProfileWhileMojangIsUnavailable() {
        mojang.answer(NOTCH_PROFILE_URI, Reply.json(NOTCH_PROFILE), Reply.status(500));
        get(NOTCH_PROFILE_URI).expectStatus().isOk();

        ticker.advance(Duration.ofHours(23));

        get(NOTCH_PROFILE_URI)
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo(NOTCH_PROFILE);
    }

    @Test
    void doesNotServeAProfileOlderThanADay() {
        mojang.answer(NOTCH_PROFILE_URI, Reply.json(NOTCH_PROFILE), Reply.status(500));
        get(NOTCH_PROFILE_URI).expectStatus().isOk();

        ticker.advance(Duration.ofHours(25));

        get(NOTCH_PROFILE_URI).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void remembersForFiveMinutesThatAPlayerDoesNotExist() {
        String unknownProfile = profileUri(MinecraftId.format(UUID.randomUUID()));
        mojang.answer(unknownProfile, Reply.status(204));

        get(unknownProfile).expectStatus().isNoContent();
        get(unknownProfile).expectStatus().isNoContent();
        assertThat(mojang.requestsTo(unknownProfile)).hasSize(1);

        ticker.advance(Duration.ofMinutes(6));
        get(unknownProfile).expectStatus().isNoContent();
        assertThat(mojang.requestsTo(unknownProfile)).hasSize(2);
    }

    @Test
    void doesNotAskMojangAboutOfflinePlayersAndNpcs() {
        get(profileUri("b50ad385829d3141a2167e7d7539ba7f")).expectStatus().isNoContent();
        get("/minecraft/profile/lookup/b50ad385829d2141a2167e7d7539ba7f")
            .expectStatus().isNotFound();

        assertThat(mojang.requestCount()).isZero();
    }

    @Test
    void aLoginSparesTheLookupsThatFollowIt() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));
        get(NOTCH_LOGIN).expectStatus().isOk();

        get(NOTCH_PROFILE_URI).expectBody(String.class).isEqualTo(NOTCH_PROFILE);
        get("/minecraft/profile/lookup/" + NOTCH_ID).expectBody().json(NOTCH_NAME_AND_ID);
        get("/minecraft/profile/lookup/name/notch").expectBody().json(NOTCH_NAME_AND_ID);

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void doesNotTrustAProfileOfAnotherPlayer() {
        mojang.answer(NOTCH_PROFILE_URI, profileOf(MinecraftId.format(UUID.randomUUID()), "Notch"));

        get(NOTCH_PROFILE_URI).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void rejectsAMalformedUuid() {
        get("/session/minecraft/profile/not-a-uuid").expectStatus().isBadRequest();

        assertThat(mojang.requestCount()).isZero();
    }
}
