package dev.slne.surf.authserver.profile;

import com.github.benmanes.caffeine.cache.Ticker;
import dev.slne.surf.authserver.AuthServerProperties;
import dev.slne.surf.authserver.StaleTolerantCache;
import dev.slne.surf.authserver.mojang.MojangClient;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

/**
 * Knows the profiles and names of players and asks Mojang only when it has to.
 *
 * <p>Profiles are kept as the signed JSON Mojang sent. Every login refreshes the player's entries.
 */
@Service
public class ProfileDirectory {

    private static final int RANDOM_UUID_VERSION = 4;

    private final MojangClient mojang;
    private final PlayerParser parser;
    private final StaleTolerantCache<UUID, byte[]> profiles;
    private final StaleTolerantCache<UUID, NameAndId> namesByUuid;
    private final StaleTolerantCache<String, NameAndId> namesByName;

    ProfileDirectory(
        MojangClient mojang,
        PlayerParser parser,
        AuthServerProperties properties,
        Ticker ticker
    ) {
        this.mojang = mojang;
        this.parser = parser;
        this.profiles = new StaleTolerantCache<>(properties.profileCache(), ticker);
        this.namesByUuid = new StaleTolerantCache<>(properties.profileCache(), ticker);
        this.namesByName = new StaleTolerantCache<>(properties.profileCache(), ticker);
    }

    public Mono<byte[]> findProfile(UUID playerUuid) {
        return canBelongToMojang(playerUuid)
            ? profiles.get(playerUuid, this::loadProfile)
            : Mono.empty();
    }

    /**
     * Returns the profile if it can be served without asking Mojang.
     */
    Optional<byte[]> findFreshProfile(UUID playerUuid) {
        return profiles.getFresh(playerUuid);
    }

    public Mono<NameAndId> findByUuid(UUID playerUuid) {
        return canBelongToMojang(playerUuid)
            ? namesByUuid.get(playerUuid, this::loadNameByUuid)
            : Mono.empty();
    }

    public Mono<NameAndId> findByName(String name) {
        return namesByName.get(normalize(name), this::loadNameByName);
    }

    /**
     * Returns the players that exist among {@code names}. Fails if one name stays unresolved.
     */
    public Mono<Collection<NameAndId>> findAllByName(List<String> names) {
        List<String> distinctNames = names.stream()
            .map(ProfileDirectory::normalize)
            .distinct()
            .toList();

        return namesByName.getAll(distinctNames, this::loadNamesByName)
            .map(Map::values);
    }

    /**
     * Remembers the profile Mojang sent with a login.
     */
    public void remember(PlayerProfile profile) {
        NameAndId player = profile.nameAndId();

        profiles.put(profile.uuid(), profile.json());
        namesByUuid.put(profile.uuid(), player);
        namesByName.put(normalize(player.name()), player);
    }

    private Mono<byte[]> loadProfile(UUID playerUuid) {
        return mojang.fetchProfile(playerUuid)
            .map(body -> parser.parseByUuid(body, playerUuid).json());
    }

    private Mono<NameAndId> loadNameByUuid(UUID playerUuid) {
        return mojang.fetchNameByUuid(playerUuid)
            .map(body -> parser.parseByUuid(body, playerUuid).nameAndId());
    }

    private Mono<NameAndId> loadNameByName(String name) {
        return mojang.fetchNameByName(name)
            .map(body -> parser.parseByName(body, name).nameAndId());
    }

    private Mono<Map<String, NameAndId>> loadNamesByName(List<String> names) {
        return mojang.fetchNamesByName(names)
            .map(parser::parseNames)
            .map(ProfileDirectory::indexByName);
    }

    private static Map<String, NameAndId> indexByName(List<NameAndId> players) {
        return players.stream()
            .collect(Collectors.toMap(
                player -> normalize(player.name()),
                Function.identity(),
                (first, _) -> first
            ));
    }

    /**
     * Mojang only issues random UUIDs. Offline players use version 3 and NPC plugins version 2.
     */
    private static boolean canBelongToMojang(UUID playerUuid) {
        return playerUuid.version() == RANDOM_UUID_VERSION;
    }

    private static String normalize(String name) {
        return name.toLowerCase(Locale.ROOT);
    }
}
