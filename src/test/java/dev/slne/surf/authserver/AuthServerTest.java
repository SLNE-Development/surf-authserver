package dev.slne.surf.authserver;

import dev.slne.surf.authserver.FakeMojang.Reply;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec;

/**
 * Runs the whole service against {@link FakeMojang} and a clock the test controls.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient(timeout = "PT10S")
@Import(AuthServerTest.ClockConfiguration.class)
abstract class AuthServerTest {

    static final String NOTCH_ID = "069a79f444e94726a5befca90e38aaf5";
    static final String NOTCH_PROFILE = """
        {"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch","properties":[\
        {"name":"textures","value":"c2tpbg==","signature":"c2lnbmVk"}],"profileActions":[]}""";
    static final String NOTCH_NAME_AND_ID = """
        {"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch"}""";

    static final String NOTCH_LOGIN =
        "/session/minecraft/hasJoined?username=Notch&serverId=-1a2b3c";

    static final FakeMojang mojang = FakeMojang.start();

    @Autowired
    WebTestClient client;

    @Autowired
    FakeTicker ticker;

    @DynamicPropertySource
    static void pointAtFakeMojang(DynamicPropertyRegistry registry) {
        registry.add("authserver.mojang.session-url", mojang::url);
        registry.add("authserver.mojang.services-url", mojang::url);
        registry.add("authserver.mojang.discovery-url", () -> mojang.url() + "/minecraft/client");
    }

    @BeforeEach
    void forgetEverything() {
        mojang.reset();
        ticker.advance(Duration.ofDays(30));
    }

    ResponseSpec get(String uri) {
        return client.get().uri(uri).exchange();
    }

    static String profileUri(String id) {
        return "/session/minecraft/profile/" + id + "?unsigned=false";
    }

    static Reply profileOf(String id, String name) {
        return Reply.json("""
            {"id":"%s","name":"%s","properties":[],"profileActions":[]}""".formatted(id, name));
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfiguration {

        @Bean
        @Primary
        FakeTicker fakeTicker() {
            return new FakeTicker();
        }
    }
}
