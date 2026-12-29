package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThat;

import dev.slne.surf.authserver.FakeMojang.Reply;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Sends several requests at once over one connection, which the shortcut for cached profiles must
 * not answer out of order.
 */
class PipeliningTest extends AuthServerTest {

    private static final Pattern STATUS = Pattern.compile("HTTP/1\\.1 (\\d{3})");
    private static final String PROFILE = request("GET", profileUri(NOTCH_ID), "");

    @LocalServerPort
    private int port;

    @Autowired
    private MeterRegistry meters;

    @BeforeEach
    void cacheTheProfile() {
        mojang.answer(profileUri(NOTCH_ID), Reply.json(NOTCH_PROFILE));
        get(profileUri(NOTCH_ID)).expectStatus().isOk();
    }

    @Test
    void answersSeveralCachedProfilesInOneGo() throws IOException {
        double answersBefore = shortcutAnswers();

        assertThat(statusesOf(PROFILE, PROFILE, PROFILE)).containsExactly("200", "200", "200");
        assertThat(shortcutAnswers()).isEqualTo(answersBefore + 3);
    }

    @Test
    void keepsAnsweringOnTheSameConnection() throws IOException {
        try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(2000);
            var answers = new Scanner(socket.getInputStream(), StandardCharsets.UTF_8);

            for (int i = 0; i < 5; i++) {
                socket.getOutputStream().write(PROFILE.getBytes(StandardCharsets.UTF_8));
                assertThat(answers.findWithinHorizon(NOTCH_ID, 0)).isNotNull();
            }
        }
    }

    /**
     * A client that sends requests but reads no answers must not fill the server's memory. The
     * login comes first, because Reactor Netty switches to automatic reads after it.
     */
    @Test
    void stopsReadingFromAClientThatDoesNotReadItsAnswers() throws IOException {
        mojang.answer(NOTCH_LOGIN, Reply.status(204));

        try (var channel = SocketChannel.open(new InetSocketAddress("localhost", port))) {
            channel.write(utf8(request("GET", NOTCH_LOGIN, "")));
            assertThat(channel.read(ByteBuffer.allocate(1000))).isPositive();

            channel.configureBlocking(false);
            ByteBuffer requests = utf8(PROFILE.repeat(1000));
            long sentBytes = 0;
            long lastProgress = System.nanoTime();
            while (System.nanoTime() - lastProgress < Duration.ofMillis(500).toNanos()) {
                int written = channel.write(requests.hasRemaining() ? requests : requests.rewind());
                sentBytes += written;
                assertThat(sentBytes).isLessThan(100_000_000);
                lastProgress = written > 0 ? System.nanoTime() : lastProgress;
            }
        }
    }

    @Test
    void survivesAProfileRequestWhoseBodyArrivesLater() throws Exception {
        String request = request("GET", profileUri(NOTCH_ID), "body");

        try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(2000);
            var answers = new Scanner(socket.getInputStream(), StandardCharsets.UTF_8);
            String headers = request.substring(0, request.length() - "body".length());
            for (String part : List.of(headers, "bo", "dy", PROFILE)) {
                socket.getOutputStream().write(part.getBytes(StandardCharsets.UTF_8));
                Thread.sleep(100);
            }

            assertThat(answers.findWithinHorizon(NOTCH_ID, 0)).isNotNull();
            assertThat(answers.findWithinHorizon(NOTCH_ID, 0)).isNotNull();
        }
    }

    @Test
    void aCachedProfileWaitsForASlowerRequestBeforeIt() throws IOException {
        mojang.answer(NOTCH_LOGIN, Reply.status(204).after(Duration.ofMillis(300)));

        assertThat(statusesOf(PROFILE, request("GET", NOTCH_LOGIN, ""), PROFILE))
            .containsExactly("200", "204", "200");
    }

    @Test
    void keepsTheOrderAfterARequestWithABody() throws IOException {
        String names = "[\"way_too_long_for_a_name\"]";
        String bulkLookup = request("POST", "/profiles/minecraft", names);

        assertThat(statusesOf(PROFILE, bulkLookup, PROFILE)).containsExactly("200", "400", "200");
        assertThat(statusesOf(request("POST", profileUri(NOTCH_ID), names), PROFILE))
            .containsExactly("405", "200");
    }

    private List<String> statusesOf(String... requests) throws IOException {
        try (var socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout(5000);
            byte[] payload = String.join("", requests).getBytes(StandardCharsets.UTF_8);
            socket.getOutputStream().write(payload);

            var answers = new Scanner(socket.getInputStream(), StandardCharsets.UTF_8);
            var statuses = new ArrayList<String>();
            while (statuses.size() < requests.length) {
                answers.findWithinHorizon(STATUS, 0);
                statuses.add(answers.match().group(1));
            }

            return statuses;
        }
    }

    private double shortcutAnswers() {
        return meters.counter("authserver.cached.profiles").count();
    }

    private static ByteBuffer utf8(String text) {
        return ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String request(String method, String uri, String body) {
        String bodyHeaders = body.isEmpty()
            ? ""
            : "Content-Type: application/json\r\nContent-Length: %d\r\n".formatted(body.length());

        return "%s %s HTTP/1.1\r\nHost: localhost\r\n%s\r\n%s"
            .formatted(method, uri, bodyHeaders, body);
    }
}
