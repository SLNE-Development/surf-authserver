package dev.slne.surf.authserver.profile;

import dev.slne.surf.authserver.ErrorBody;
import dev.slne.surf.authserver.MinecraftId;
import dev.slne.surf.authserver.PlayerName;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/**
 * Serves profiles and names under the paths of api.minecraftservices.com and api.mojang.com.
 *
 * <p>Profiles are always signed. authlib accepts that even if it asked for an unsigned profile.
 */
@RestController
class ProfileController {

    private static final int MAX_NAMES_PER_REQUEST = 10;

    private final ProfileDirectory directory;

    ProfileController(ProfileDirectory directory) {
        this.directory = directory;
    }

    @GetMapping("/session/minecraft/profile/{id}")
    Mono<ResponseEntity<byte[]>> profile(@PathVariable String id) {
        return directory.findProfile(parseUuid(id))
            .map(profile -> ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(profile))
            .defaultIfEmpty(ResponseEntity.noContent().build());
    }

    @GetMapping({"/minecraft/profile/lookup/{id}", "/user/profile/{id}"})
    Mono<NameAndId> nameByUuid(@PathVariable String id) {
        return directory.findByUuid(parseUuid(id))
            .switchIfEmpty(Mono.error(() -> new PlayerNotFoundException("id " + id)));
    }

    @GetMapping({"/minecraft/profile/lookup/name/{name}", "/users/profiles/minecraft/{name}"})
    Mono<NameAndId> nameByName(@PathVariable String name) {
        requireValidName(name);

        return directory.findByName(name)
            .switchIfEmpty(Mono.error(() -> new PlayerNotFoundException("name " + name)));
    }

    @PostMapping({"/minecraft/profile/lookup/bulk/byname", "/profiles/minecraft"})
    Mono<Collection<NameAndId>> namesByName(@RequestBody List<String> names) {
        if (names.isEmpty() || names.size() > MAX_NAMES_PER_REQUEST) {
            throw badRequest("Expected 1 to " + MAX_NAMES_PER_REQUEST + " names");
        }

        names.forEach(ProfileController::requireValidName);

        return directory.findAllByName(names);
    }

    @ExceptionHandler
    ResponseEntity<ErrorBody> handle(PlayerNotFoundException exception) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ErrorBody(exception.getMessage()));
    }

    private static UUID parseUuid(String id) {
        return MinecraftId.parse(id).orElseThrow(() -> badRequest("Malformed UUID"));
    }

    private static void requireValidName(@Nullable String name) {
        if (name == null || !PlayerName.isValid(name)) {
            throw badRequest("Malformed player name");
        }
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}
