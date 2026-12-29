package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "authserver.mojang.source-addresses=127.0.0.1,127.0.0.2,127.0.0.3",
    "authserver.mojang.lookups-per-minute=20",
})
class SourceAddressTest extends AuthServerTest {

    private static final int ADDRESSES = 3;
    private static final int BURST_PER_ADDRESS = 10;

    @Test
    void spreadsLookupsOverAllAddresses() {
        for (int i = 0; i < 2 * ADDRESSES; i++) {
            get(unknownProfile(Reply.status(204))).expectStatus().isNoContent();
        }

        assertThat(mojang.sourceAddresses()).containsExactlyInAnyOrder(
            "127.0.0.1", "127.0.0.2", "127.0.0.3", "127.0.0.1", "127.0.0.2", "127.0.0.3"
        );
    }

    @Test
    void givesEachAddressItsOwnBudget() {
        for (int i = 0; i < ADDRESSES * BURST_PER_ADDRESS; i++) {
            get(unknownProfile(Reply.status(204))).expectStatus().isNoContent();
        }

        get(unknownProfile(Reply.status(204)))
            .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    }

    @Test
    void repeatsALimitedLookupFromAnotherAddress() {
        mojang.answer(
            profileUri(NOTCH_ID),
            Reply.rateLimited(Duration.ofMinutes(5)),
            Reply.json(NOTCH_PROFILE)
        );

        get(profileUri(NOTCH_ID)).expectStatus().isOk();

        assertThat(mojang.sourceAddresses()).hasSize(2).doesNotHaveDuplicates();
    }

    @Test
    void restsALimitedAddressUntilItsPauseEnds() {
        String limitedProfile = profileUri(NOTCH_ID);
        mojang.answer(
            limitedProfile,
            Reply.rateLimited(Duration.ofMinutes(5)),
            Reply.json(NOTCH_PROFILE)
        );
        get(limitedProfile).expectStatus().isOk();
        String limitedAddress = mojang.sourceAddresses().getFirst();

        assertThat(sourcesOfLookups(2 * ADDRESSES)).doesNotContain(limitedAddress);

        ticker.advance(Duration.ofMinutes(5));
        assertThat(sourcesOfLookups(2 * ADDRESSES)).contains(limitedAddress);
    }

    @Test
    void sharesTheLoadOfALimitedAddressEvenly() {
        mojang.answer(
            profileUri(NOTCH_ID),
            Reply.rateLimited(Duration.ofMinutes(5)),
            Reply.json(NOTCH_PROFILE)
        );
        get(profileUri(NOTCH_ID)).expectStatus().isOk();

        List<String> sources = sourcesOfLookups(8);

        assertThat(Set.copyOf(sources)).hasSize(2)
            .allSatisfy(source -> assertThat(Collections.frequency(sources, source)).isEqualTo(4));
    }

    @Test
    void sendsALimitedLoginThroughAnotherAddress() {
        mojang.answer(
            NOTCH_LOGIN,
            Reply.rateLimited(Duration.ofMinutes(5)),
            Reply.json(NOTCH_PROFILE)
        );

        get(NOTCH_LOGIN).expectStatus().isOk();
        get(NOTCH_LOGIN).expectStatus().isOk();
        get(NOTCH_LOGIN).expectStatus().isOk();

        List<String> sources = mojang.sourceAddresses();
        assertThat(sources).hasSize(4);
        assertThat(sources.subList(1, 4)).doesNotContain(sources.getFirst());
    }

    @Test
    void stillTriesALoginWhenEveryAddressIsLimited() {
        mojang.answer(NOTCH_LOGIN, Reply.rateLimited(Duration.ofMinutes(5)));
        for (int i = 0; i < ADDRESSES; i++) {
            get(NOTCH_LOGIN).expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        }

        mojang.answer(NOTCH_LOGIN, Reply.json(NOTCH_PROFILE));

        get(NOTCH_LOGIN).expectStatus().isOk();
    }

    private List<String> sourcesOfLookups(int count) {
        int before = mojang.requestCount();
        for (int i = 0; i < count; i++) {
            get(unknownProfile(Reply.status(204))).expectStatus().isNoContent();
        }

        return mojang.sourceAddresses().subList(before, before + count);
    }

    private static String unknownProfile(Reply reply) {
        String uri = profileUri(MinecraftId.format(UUID.randomUUID()));
        mojang.answer(uri, reply);
        return uri;
    }
}
