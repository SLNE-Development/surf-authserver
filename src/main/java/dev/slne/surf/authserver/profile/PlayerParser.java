package dev.slne.surf.authserver.profile;

import dev.slne.surf.authserver.MinecraftId;
import dev.slne.surf.authserver.mojang.MojangUnavailableException;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.aot.hint.annotation.RegisterReflectionForBinding;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads Mojang's player JSON.
 *
 * <p>Every method throws {@link MojangUnavailableException} for an answer it cannot trust. An
 * answer about a single player must match the requested one.
 */
@Component
@RegisterReflectionForBinding(NameAndId.class)
public class PlayerParser {

    private final JsonMapper json;

    PlayerParser(JsonMapper json) {
        this.json = json;
    }

    /**
     * Parses an answer that must describe the player called {@code expectedName}, in any case.
     */
    public PlayerProfile parseByName(byte[] body, String expectedName) {
        PlayerProfile profile = parse(body);
        if (!profile.nameAndId().name().equalsIgnoreCase(expectedName)) {
            throw new MojangUnavailableException("Mojang answered for a different name");
        }

        return profile;
    }

    /**
     * Parses an answer that must describe the player with {@code expectedUuid}.
     */
    PlayerProfile parseByUuid(byte[] body, UUID expectedUuid) {
        PlayerProfile profile = parse(body);
        if (!profile.uuid().equals(expectedUuid)) {
            throw new MojangUnavailableException("Mojang answered for a different UUID");
        }

        return profile;
    }

    List<NameAndId> parseNames(byte[] body) {
        NameAndId[] players = read(body, NameAndId[].class);
        for (NameAndId player : players) {
            uuidOf(player);
        }

        return List.of(players);
    }

    private PlayerProfile parse(byte[] body) {
        NameAndId player = read(body, NameAndId.class);

        return new PlayerProfile(uuidOf(player), player, body);
    }

    private static UUID uuidOf(@Nullable NameAndId player) {
        if (player == null || player.id() == null || player.name() == null) {
            throw new MojangUnavailableException("Mojang sent a player without name or UUID");
        }

        return MinecraftId.parse(player.id())
            .orElseThrow(() -> new MojangUnavailableException("Mojang sent a malformed UUID"));
    }

    private <T> T read(byte[] body, Class<T> type) {
        T value;
        try {
            value = json.readValue(body, type);
        } catch (JacksonException e) {
            throw new MojangUnavailableException("Mojang sent unreadable player data", e);
        }

        if (value == null) {
            throw new MojangUnavailableException("Mojang sent no player data");
        }

        return value;
    }
}
