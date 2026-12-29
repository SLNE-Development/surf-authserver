package dev.slne.surf.authserver.mojang;

import java.io.Serial;

/**
 * Mojang gave no usable answer, so nothing is known about the player in question.
 */
public class MojangUnavailableException extends RuntimeException {

  @Serial
  private static final long serialVersionUID = 7207393988669596247L;

  public MojangUnavailableException(String message) {
        super(message);
    }

    public MojangUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
