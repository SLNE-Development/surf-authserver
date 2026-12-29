package dev.slne.surf.authserver.mojang;

import java.util.Locale;
import java.util.Set;

/**
 * The Mojang endpoints this service calls. Each has its own rate limit pause and metrics.
 */
enum MojangEndpoint {
    LOGIN(Set.of(204)),
    PROFILE(Set.of(204)),
    NAME_BY_NAME(Set.of(204, 404)),
    NAME_BY_UUID(Set.of(204, 404)),
    NAMES_BY_NAME(Set.of()),
    PUBLIC_KEYS(Set.of()),
    DISCOVERY(Set.of());

    private final Set<Integer> missingPlayerStatuses;

    MojangEndpoint(Set<Integer> missingPlayerStatuses) {
        this.missingPlayerStatuses = missingPlayerStatuses;
    }

    /**
     * Tells whether the status says that the player does not exist or is not logged in.
     */
    boolean isMissingPlayer(int status) {
        return missingPlayerStatuses.contains(status);
    }

    String metricTag() {
        return name().toLowerCase(Locale.ROOT);
    }
}
