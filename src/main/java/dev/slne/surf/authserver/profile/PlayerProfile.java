package dev.slne.surf.authserver.profile;

import java.util.UUID;

/**
 * A profile whose identity was checked against the request it answers.
 *
 * @param json the body exactly as Mojang sent it, so that the skin signature stays valid
 */
public record PlayerProfile(UUID uuid, NameAndId nameAndId, byte[] json) {
}
