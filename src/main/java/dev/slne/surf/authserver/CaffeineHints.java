package dev.slne.surf.authserver;

import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;

/**
 * Makes the cache classes behind {@link StaleTolerantCache} available in the native image.
 *
 * <p>Caffeine picks a generated class by the features of a cache and loads it by name. A cache with
 * other features needs other classes; the native image then fails at startup and names them.
 */
class CaffeineHints implements RuntimeHintsRegistrar {

    private static final List<String> GENERATED_CLASSES = List.of(
        "com.github.benmanes.caffeine.cache.SSMSA",
        "com.github.benmanes.caffeine.cache.PSWMS"
    );

    @Override
    public void registerHints(RuntimeHints hints, @Nullable ClassLoader classLoader) {
        hints.reflection().registerTypes(
            GENERATED_CLASSES.stream().map(TypeReference::of).toList(),
            type -> type.withMembers(
                MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                MemberCategory.ACCESS_DECLARED_FIELDS
            )
        );
    }
}
