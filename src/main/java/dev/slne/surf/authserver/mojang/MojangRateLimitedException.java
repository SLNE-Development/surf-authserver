package dev.slne.surf.authserver.mojang;

import java.io.Serial;

/**
 * Mojang rejected a request because this service sent too many.
 */
class MojangRateLimitedException extends MojangUnavailableException {

  @Serial
  private static final long serialVersionUID = 2572282006090169401L;

  MojangRateLimitedException() {
        super("Mojang limits the request rate");
    }
}
