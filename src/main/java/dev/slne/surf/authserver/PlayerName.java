package dev.slne.surf.authserver;

/**
 * The name rule of the vanilla server, which also admits legacy names with special characters.
 */
public final class PlayerName {

    private static final int MAX_LENGTH = 16;

    private PlayerName() {
    }

    public static boolean isValid(String name) {
        return !name.isEmpty()
            && name.length() <= MAX_LENGTH
            && name.chars().allMatch(character -> character > ' ' && character < 0x7F);
    }
}
