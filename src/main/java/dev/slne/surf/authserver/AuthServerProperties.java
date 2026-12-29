package dev.slne.surf.authserver;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Settings of the auth server.
 *
 * @param publicUrl base URL under which the game servers reach this service; the discovery document
 *     points them to it
 */
@ConfigurationProperties("authserver")
public record AuthServerProperties(
    @DefaultValue("http://localhost:8080") URI publicUrl,
    @DefaultValue Mojang mojang,
    @DefaultValue ProfileCache profileCache,
    @DefaultValue OfflinePlayers offlinePlayers
) {

    /**
     * Where Mojang is and how hard it may be hit.
     *
     * @param lookupsPerMinute average rate of profile and name requests from each source address;
     *     logins do not count. The Minecraft Wiki puts Mojang's limit at 200 requests per 2 minutes
     *     and IP address.
     * @param sourceAddresses IPv4 addresses of this machine to send requests from, in turn; if
     *     empty, the operating system chooses
     */
    public record Mojang(
        @DefaultValue("https://sessionserver.mojang.com") URI sessionUrl,
        @DefaultValue("https://api.minecraftservices.com") URI servicesUrl,
        @DefaultValue("https://discovery.minecraftservices.com/minecraft/client") URI discoveryUrl,
        @DefaultValue("75") int lookupsPerMinute,
        @DefaultValue List<InetAddress> sourceAddresses
    ) {

        public Mojang {
            for (InetAddress address : sourceAddresses) {
                if (!(address instanceof Inet4Address)) {
                    throw new IllegalArgumentException(
                        "Source address must be IPv4: " + address.getHostAddress()
                    );
                }
            }
        }
    }

    /**
     * How long profiles and names are kept.
     *
     * @param freshFor age up to which an entry is served without asking Mojang
     * @param staleFor age up to which an entry is served when Mojang cannot answer
     * @param maximumSize entries per cache
     */
    public record ProfileCache(
        @DefaultValue("30m") Duration freshFor,
        @DefaultValue("24h") Duration staleFor,
        @DefaultValue("10000") long maximumSize
    ) {
    }

    /**
     * Lets players without a Mojang account in. Only for development servers.
     */
    public record OfflinePlayers(@DefaultValue("false") boolean enabled) {
    }
}
