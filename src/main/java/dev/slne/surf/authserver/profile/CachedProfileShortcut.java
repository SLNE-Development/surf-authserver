package dev.slne.surf.authserver.profile;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.boot.reactor.netty.NettyServerCustomizer;
import org.springframework.stereotype.Component;
import reactor.netty.NettyPipeline;
import reactor.netty.http.server.HttpServer;

/**
 * Installs a {@link CachedProfileHandler} on every connection.
 */
@Component
class CachedProfileShortcut implements NettyServerCustomizer {

    private final ProfileDirectory directory;
    private final Counter answers;

    CachedProfileShortcut(ProfileDirectory directory, MeterRegistry meters) {
        this.directory = directory;
        this.answers = meters.counter("authserver.cached.profiles");
    }

    @Override
    public HttpServer apply(HttpServer server) {
        return server.doOnChannelInit((_, channel, _) -> channel.pipeline().addBefore(
            NettyPipeline.HttpTrafficHandler,
            "cachedProfileHandler",
            new CachedProfileHandler(directory, answers)
        ));
    }
}
