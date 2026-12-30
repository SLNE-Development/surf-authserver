package dev.slne.surf.authserver.profile;

import java.io.Serial;

/**
 * Mojang knows no player with the requested name or UUID.
 */
class PlayerNotFoundException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 4182960357714425903L;

    PlayerNotFoundException(String player) {
        super("Couldn't find any profile with " + player, null, false, false);
    }
}
