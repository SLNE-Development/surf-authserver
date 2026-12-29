package dev.slne.surf.authserver;

import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Converts between UUIDs and the undashed form Mojang uses.
 */
public final class MinecraftId {

    private static final int DASHED_LENGTH = 36;
    private static final int UNDASHED_LENGTH = 32;

    private MinecraftId() {
    }

    public static String format(UUID uuid) {
        return uuid.toString().replace("-", "");
    }

    /**
     * Parses a UUID with or without dashes.
     */
    public static Optional<UUID> parse(String text) {
        String digits = text.length() == DASHED_LENGTH ? text.replace("-", "") : text;
        if (digits.length() != UNDASHED_LENGTH || !isHexadecimal(digits)) {
            return Optional.empty();
        }

        int middle = UNDASHED_LENGTH / 2;
        long mostSignificantBits = HexFormat.fromHexDigitsToLong(digits, 0, middle);
        long leastSignificantBits = HexFormat.fromHexDigitsToLong(digits, middle, UNDASHED_LENGTH);

        return Optional.of(new UUID(mostSignificantBits, leastSignificantBits));
    }

    private static boolean isHexadecimal(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!HexFormat.isHexDigit(text.charAt(i))) {
                return false;
            }
        }

        return true;
    }
}
