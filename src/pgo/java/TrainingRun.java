import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Puts an instrumented auth server under typical load, so that it records a profile for the
 * optimized native image.
 *
 * <p>Runs in the Docker build with a stand-in for Mojang. Usage:
 * {@code java TrainingRun.java <executable> <profile to write>}
 */
class TrainingRun {

    private static final String SERVER = "http://localhost:8080";
    private static final Duration LOAD_DURATION = Duration.ofSeconds(20);
    private static final Duration STARTUP_TIMEOUT = Duration.ofSeconds(30);
    private static final int CLIENTS = 32;
    private static final List<String> PLAYER_IDS = createPlayerIds(200);

    private static final HttpClient client = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .build();

    public static void main(String[] args) throws Exception {
        HttpServer mojang = startMojang();
        Process authServer = startAuthServer(Path.of(args[0]), Path.of(args[1]), mojang);

        try {
            awaitStartup();
            applyLoad();
        } finally {
            authServer.destroy();
            authServer.waitFor(1, TimeUnit.MINUTES);
            mojang.stop(0);
        }
    }

    private static HttpServer startMojang() throws IOException {
        var address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        var server = HttpServer.create(address, 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String lastSegment = path.substring(path.lastIndexOf('/') + 1);
            boolean isProfileRequest = PLAYER_IDS.contains(lastSegment);
            String profile = profile(isProfileRequest ? lastSegment : PLAYER_IDS.getFirst());
            boolean isBulkLookup = exchange.getRequestMethod().equals("POST");
            byte[] body = (isBulkLookup ? "[" + profile + "]" : profile)
                .getBytes(StandardCharsets.UTF_8);

            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (exchange) {
                exchange.getResponseBody().write(body);
            }
        });
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.start();

        return server;
    }

    private static Process startAuthServer(Path executable, Path profile, HttpServer mojang)
        throws IOException {
        var builder = new ProcessBuilder(
            executable.toAbsolutePath().toString(),
            "-XX:ProfilesDumpFile=" + profile.toAbsolutePath()
        );
        String mojangUrl = "http://localhost:" + mojang.getAddress().getPort();
        builder.environment().put("AUTHSERVER_MOJANG_SESSION_URL", mojangUrl);
        builder.environment().put("AUTHSERVER_MOJANG_SERVICES_URL", mojangUrl);
        builder.environment().put("AUTHSERVER_MOJANG_LOOKUPS_PER_MINUTE", "1000000");

        return builder.inheritIO().start();
    }

    private static void awaitStartup() throws InterruptedException {
        long deadline = System.nanoTime() + STARTUP_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            try {
                send(get("/actuator/health"));
                return;
            } catch (IOException _) {
                Thread.sleep(200);
            }
        }

        throw new IllegalStateException("The auth server did not start");
    }

    private static void applyLoad() throws InterruptedException, ExecutionException {
        long end = System.nanoTime() + LOAD_DURATION.toNanos();

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Void>> clients = executor.invokeAll(
                Collections.nCopies(CLIENTS, () -> {
                    while (System.nanoTime() < end) {
                        send(randomRequest());
                    }

                    return null;
                })
            );
            for (Future<Void> finishedClient : clients) {
                finishedClient.get();
            }
        }
    }

    /**
     * Picks mostly cached profiles, some logins and a few of the other lookups.
     */
    private static HttpRequest randomRequest() {
        var random = ThreadLocalRandom.current();
        String playerId = PLAYER_IDS.get(random.nextInt(PLAYER_IDS.size()));
        int percent = random.nextInt(100);
        if (percent < 80) {
            return get("/session/minecraft/profile/" + playerId + "?unsigned=false");
        }

        if (percent < 95) {
            String serverId = Long.toHexString(random.nextLong());
            return get("/session/minecraft/hasJoined?username=Player&serverId=" + serverId);
        }

        if (percent < 98) {
            return get("/minecraft/profile/lookup/name/Player");
        }

        return HttpRequest.newBuilder(URI.create(SERVER + "/minecraft/profile/lookup/bulk/byname"))
            .header("Content-Type", "application/json")
            .POST(BodyPublishers.ofString("[\"Player\"]"))
            .build();
    }

    private static HttpRequest get(String uri) {
        return HttpRequest.newBuilder(URI.create(SERVER + uri)).build();
    }

    private static void send(HttpRequest request) throws IOException, InterruptedException {
        int status = client.send(request, BodyHandlers.discarding()).statusCode();
        if (status != 200) {
            throw new IllegalStateException(request.uri() + " answered with status " + status);
        }
    }

    private static List<String> createPlayerIds(int count) {
        return Stream.generate(UUID::randomUUID)
            .limit(count)
            .map(id -> id.toString().replace("-", ""))
            .toList();
    }

    private static String profile(String playerId) {
        return """
            {"id":"%s","name":"Player","properties":[\
            {"name":"textures","value":"%s","signature":"%s"}],"profileActions":[]}"""
            .formatted(playerId, "A".repeat(420), "B".repeat(684));
    }
}
