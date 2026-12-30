package dev.slne.surf.authserver;

/**
 * The part of Mojang's error format that authlib and Minestom read.
 */
public record ErrorBody(String errorMessage) {
}
