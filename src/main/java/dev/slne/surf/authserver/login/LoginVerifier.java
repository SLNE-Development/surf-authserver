package dev.slne.surf.authserver.login;

import dev.slne.surf.authserver.AuthServerProperties;
import dev.slne.surf.authserver.MinecraftId;
import dev.slne.surf.authserver.mojang.MojangClient;
import dev.slne.surf.authserver.profile.PlayerParser;
import dev.slne.surf.authserver.profile.PlayerProfile;
import dev.slne.surf.authserver.profile.ProfileDirectory;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Decides who may log in.
 *
 * <p>Asks Mojang about every login; no cached answer ever authenticates a player. Offline players
 * get in only if {@link AuthServerProperties.OfflinePlayers} is enabled and Mojang denied the
 * login. An unreachable Mojang never admits anyone.
 */
@Service
@RegisterReflectionForBinding(LoginVerifier.OfflineProfile.class)
public class LoginVerifier {

    private static final Logger log = LoggerFactory.getLogger(LoginVerifier.class);

    private final MojangClient mojang;
    private final PlayerParser parser;
    private final ProfileDirectory directory;
    private final JsonMapper json;
    private final boolean admitsOfflinePlayers;

    LoginVerifier(
        MojangClient mojang,
        PlayerParser parser,
        ProfileDirectory directory,
        JsonMapper json,
        AuthServerProperties properties
    ) {
        this.mojang = mojang;
        this.parser = parser;
        this.directory = directory;
        this.json = json;
        this.admitsOfflinePlayers = properties.offlinePlayers().enabled();

        if (admitsOfflinePlayers) {
            log.warn("Offline players are enabled: anyone can join under any name. "
                + "Never point a production server at this instance.");
        }
    }

    /**
     * Returns the profile JSON of the authenticated player, or completes empty if the player must
     * be rejected.
     *
     * @param address the player's IP address if the game server wants Mojang to check it
     */
    Mono<byte[]> verify(String username, String serverId, @Nullable String address) {
        Mono<byte[]> authenticated = mojang.verifyLogin(username, serverId, address)
            .map(body -> parser.parseByName(body, username))
            .doOnNext(directory::remember)
            .map(PlayerProfile::json);

        return admitsOfflinePlayers
            ? authenticated.switchIfEmpty(Mono.fromSupplier(() -> offlineProfile(username)))
            : authenticated;
    }

    private byte[] offlineProfile(String username) {
        log.info("Admitting offline player {}", username);

        return json.writeValueAsBytes(new OfflineProfile(offlineId(username), username, List.of()));
    }

    /**
     * Derives the UUID the vanilla server gives this player in offline mode.
     */
    private static String offlineId(String username) {
        byte[] seed = ("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8);

        return MinecraftId.format(UUID.nameUUIDFromBytes(seed));
    }

    record OfflineProfile(String id, String name, List<String> properties) {
    }
}
