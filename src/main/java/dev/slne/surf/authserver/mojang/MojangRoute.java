package dev.slne.surf.authserver.mojang;

import com.github.benmanes.caffeine.cache.Ticker;
import io.netty.channel.ChannelOption;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;
import reactor.netty.resources.ConnectionProvider;

/**
 * One way to Mojang: a source address with its own connections and its own rate limit.
 *
 * <p>Logins use separate connections, so lookups cannot hold them up.
 *
 * @param name the source address, or {@code default} if the operating system chooses it
 */
record MojangRoute(String name, WebClient logins, WebClient lookups, RequestThrottle throttle) {

    private static final Duration CONNECT_TIMEOUT = Duration.ofMillis(1500);
    private static final Duration IDLE_CONNECTION_LIFETIME = Duration.ofSeconds(30);
    private static final Duration LONGEST_WAIT_FOR_CONNECTION = Duration.ofSeconds(1);
    private static final int LOGIN_CONNECTIONS = 256;
    private static final int LOOKUP_CONNECTIONS = 32;

    static MojangRoute from(@Nullable InetAddress source, int lookupsPerMinute, Ticker ticker) {
        String name = source != null ? source.getHostAddress() : "default";

        return new MojangRoute(
            name,
            webClient("mojang-logins-" + name, LOGIN_CONNECTIONS, source),
            webClient("mojang-lookups-" + name, LOOKUP_CONNECTIONS, source),
            new RequestThrottle(lookupsPerMinute, ticker)
        );
    }

    WebClient clientFor(MojangEndpoint endpoint) {
        return endpoint == MojangEndpoint.LOGIN ? logins : lookups;
    }

    private static WebClient webClient(
        String poolName,
        int connections,
        @Nullable InetAddress source
    ) {
        var connectionProvider = ConnectionProvider.builder(poolName)
            .maxConnections(connections)
            .pendingAcquireTimeout(LONGEST_WAIT_FOR_CONNECTION)
            .maxIdleTime(IDLE_CONNECTION_LIFETIME)
            .build();
        var httpClient = HttpClient.create(connectionProvider)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) CONNECT_TIMEOUT.toMillis())
            .compress(true);
        if (source != null) {
            httpClient = httpClient.bindAddress(() -> new InetSocketAddress(source, 0));
        }

        return WebClient.builder()
            .clientConnector(new ReactorClientHttpConnector(httpClient))
            .build();
    }
}
