package dev.slne.surf.authserver;

import dev.slne.surf.authserver.FakeMojang.Reply;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "authserver.offline-players.enabled=true")
class OfflinePlayersTest extends AuthServerTest {


    @Test
    void acceptsAnUnauthenticatedPlayerUnderTheOfflineId() {
        mojang.answer(NOTCH_LOGIN, Reply.status(204));

        get(NOTCH_LOGIN)
            .expectStatus().isOk()
            .expectBody()
            .json("""
                {"id":"b50ad385829d3141a2167e7d7539ba7f","name":"Notch","properties":[]}""");
    }

    @Test
    void stillUsesTheRealProfileOfAnAuthenticatedPlayer() {
        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));

        get(NOTCH_LOGIN)
            .expectStatus().isOk()
            .expectBody(String.class).isEqualTo(NOTCH_PROFILE);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 429, 503})
    void doesNotTurnARealPlayerIntoAnOfflinePlayerWhenMojangIsDown(int status) {
        mojang.answer(NOTCH_LOGIN, Reply.status(status));

        get(NOTCH_LOGIN)
            .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void keepsTheOfflineIdentityOutOfTheProfileCache() {
        String lookup = "/minecraft/profile/lookup/name/notch";
        mojang.answer(NOTCH_LOGIN, Reply.status(204));
        mojang.answer(lookup, Reply.json(NOTCH_NAME_AND_ID));

        get(NOTCH_LOGIN).expectStatus().isOk();

        get(lookup)
            .expectBody().json(NOTCH_NAME_AND_ID);
    }
}
