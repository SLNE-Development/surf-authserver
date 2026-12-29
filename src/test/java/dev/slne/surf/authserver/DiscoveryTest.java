package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = "authserver.public-url=http://authserver:8080")
class DiscoveryTest extends AuthServerTest {

    private static final String DISCOVERY = "/minecraft/client";
    private static final String MOJANG_DOCUMENT = """
        {"environment":"prod","product":"minecraft","discovery":{
        "authentication":{"endpoints":{
          "getPublicKeys":{"uri":"https://api.minecraftservices.com/publickeys"},
          "loginXbox":{"uri":"https://api.minecraftservices.com/authentication/login_with_xbox"}}},
        "session":{"endpoints":{
          "getProfileById":{"uri":"https://sessionserver.mojang.com/session/minecraft/profile/{profileId}"},
          "verify":{"uri":"https://sessionserver.mojang.com/session/minecraft/hasJoined"},
          "join":{"uri":"https://sessionserver.mojang.com/session/minecraft/join"}}},
        "profiles":{"endpoints":{
          "getManyByName":{"uri":"https://api.mojang.com/profiles/minecraft"},
          "getByName":{"uri":"https://api.mojang.com/users/profiles/minecraft/{name}"},
          "getTexture":{"validUris":["https://textures.minecraft.net/texture/{textureId}"]}}}}}""";

    @Test
    void pointsGameServersToThisService() {
        mojang.answer(DISCOVERY, Reply.json(MOJANG_DOCUMENT));

        get(DISCOVERY)
            .expectStatus().isOk()
            .expectBody()
            .jsonPath("$.discovery.session.endpoints.verify.uri")
            .isEqualTo("http://authserver:8080/session/minecraft/hasJoined")
            .jsonPath("$.discovery.session.endpoints.getProfileById.uri")
            .isEqualTo("http://authserver:8080/session/minecraft/profile/{profileId}")
            .jsonPath("$.discovery.profiles.endpoints.getByName.uri")
            .isEqualTo("http://authserver:8080/minecraft/profile/lookup/name/{name}")
            .jsonPath("$.discovery.profiles.endpoints.getManyByName.uri")
            .isEqualTo("http://authserver:8080/minecraft/profile/lookup/bulk/byname")
            .jsonPath("$.discovery.authentication.endpoints.getPublicKeys.uri")
            .isEqualTo("http://authserver:8080/publickeys");
    }

    @Test
    void leavesEverythingElseAtMojang() {
        mojang.answer(DISCOVERY, Reply.json(MOJANG_DOCUMENT));

        get(DISCOVERY)
            .expectBody()
            .jsonPath("$.environment").isEqualTo("prod")
            .jsonPath("$.discovery.session.endpoints.join.uri")
            .isEqualTo("https://sessionserver.mojang.com/session/minecraft/join")
            .jsonPath("$.discovery.profiles.endpoints.getTexture.validUris[0]")
            .isEqualTo("https://textures.minecraft.net/texture/{textureId}");
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 429, 500})
    void keepsAnsweringWhileMojangIsUnavailable(int status) {
        mojang.answer(DISCOVERY, Reply.json(MOJANG_DOCUMENT), Reply.status(status));
        get(DISCOVERY).expectStatus().isOk();

        ticker.advance(Duration.ofHours(20));

        get(DISCOVERY).expectStatus().isOk();
    }

    @Test
    void refusesADocumentWithoutTheEndpointsItHasToRewrite() {
        mojang.answer(DISCOVERY, Reply.json("""
            {"environment":"prod","product":"minecraft","discovery":{}}"""));

        get(DISCOVERY)
            .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void doesNotRelayADocumentWithoutPublicKeys() {
        mojang.answer("/publickeys", Reply.json("{}"));

        get("/publickeys").expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void stopsAskingForADocumentThatMojangLimits() {
        mojang.answer("/publickeys", Reply.rateLimited(Duration.ofMinutes(2)));

        get("/publickeys").expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        get("/publickeys").expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);

        assertThat(mojang.requestCount()).isEqualTo(1);
    }

    @Test
    void relaysThePublicKeysOnce() {
        String keys = """
            {"profilePropertyKeys":[{"publicKey":"a"}],\
            "playerCertificateKeys":[{"publicKey":"b"}]}""";
        mojang.answer("/publickeys", Reply.json(keys));

        for (int i = 0; i < 3; i++) {
            get("/publickeys")
                .expectStatus().isOk()
                .expectBody(String.class).isEqualTo(keys);
        }

        assertThat(mojang.requestCount()).isEqualTo(1);
    }
}
