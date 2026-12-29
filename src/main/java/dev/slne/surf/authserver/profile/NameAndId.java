package dev.slne.surf.authserver.profile;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * A player's current name and undashed UUID, as Mojang's name endpoints return them.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record NameAndId(String id, String name) {
}
