package dev.slne.surf.authserver;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import org.jspecify.annotations.Nullable;

/**
 * An HTTP server that stands in for every Mojang host.
 *
 * <p>Requests without a scripted reply get a 500, so a test notices a call it did not expect.
 */
final class FakeMojang {

    private final HttpServer server;
    private final Map<String, Deque<Reply>> repliesByUri = new ConcurrentHashMap<>();
    private final List<Request> requests = new CopyOnWriteArrayList<>();

    private FakeMojang(HttpServer server) {
        this.server = server;
    }

    static FakeMojang start() {
        try {
            var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
            var fakeMojang = new FakeMojang(HttpServer.create(address, 0));
            fakeMojang.server.createContext("/", fakeMojang::handle);
            fakeMojang.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
            fakeMojang.server.start();
            return fakeMojang;
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to start the fake Mojang server", e);
        }
    }

    String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /**
     * Scripts the replies for one URI; the last reply repeats.
     */
    void answer(String uri, Reply... replies) {
        repliesByUri.put(uri, new ArrayDeque<>(List.of(replies)));
    }

    List<Request> requestsTo(String uri) {
        return requests.stream().filter(request -> request.uri().equals(uri)).toList();
    }

    int requestCount() {
        return requests.size();
    }

    /**
     * Returns the IP address each request came from, in the order of the requests.
     */
    List<String> sourceAddresses() {
        return requests.stream().map(Request::sourceAddress).toList();
    }

    void reset() {
        repliesByUri.clear();
        requests.clear();
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String uri = exchange.getRequestURI().toString();
            var body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String source = exchange.getRemoteAddress().getAddress().getHostAddress();
            requests.add(new Request(uri, body, source));

            Reply reply = nextReply(uri);
            sleep(reply.delay());
            reply.headers().forEach(exchange.getResponseHeaders()::set);
            byte[] payload = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(reply.status(), payload.length == 0 ? -1 : payload.length);

            if (payload.length > 0) {
                exchange.getResponseBody().write(payload);
            }
        }
    }

    private Reply nextReply(String uri) {
        Deque<Reply> replies = repliesByUri.get(uri);
        if (replies == null) {
            return Reply.status(500);
        }

        synchronized (replies) {
            return replies.size() > 1 ? replies.removeFirst() : replies.getFirst();
        }
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    record Request(String uri, String body, String sourceAddress) {
    }

    record Reply(int status, String body, Map<String, String> headers, Duration delay) {

        static Reply json(String body) {
            return new Reply(
                200,
                body,
                Map.of("Content-Type", "application/json"),
                Duration.ZERO
            );
        }

        static Reply status(int status) {
            return new Reply(status, "", Map.of(), Duration.ZERO);
        }

        static Reply rateLimited(Duration retryAfter) {
            return rateLimited(Long.toString(retryAfter.toSeconds()));
        }

        static Reply rateLimited(@Nullable String retryAfter) {
            Map<String, String> headers = retryAfter == null
                ? Map.of()
                : Map.of("Retry-After", retryAfter);
            return new Reply(429, "", headers, Duration.ZERO);
        }

        Reply after(Duration newDelay) {
            return new Reply(status, body, headers, newDelay);
        }
    }
}
