package dev.slne.surf.authserver.login;

import dev.slne.surf.authserver.PlayerName;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

@RestController
class LoginController {

    /**
     * Covers the signed hexadecimal SHA-1 digest up to Minecraft 26.3 and the Base32 id from 26.4.
     * Deliberately wider than both, because only Mojang can tell whether an id is valid.
     */
    private static final Pattern SERVER_ID = Pattern.compile("[0-9A-Za-z_-]{1,128}");

    private final LoginVerifier verifier;

    LoginController(LoginVerifier verifier) {
        this.verifier = verifier;
    }

    @GetMapping("/session/minecraft/hasJoined")
    Mono<ResponseEntity<byte[]>> hasJoined(
        @RequestParam String username,
        @RequestParam String serverId,
        @RequestParam(name = "ip", required = false) String address
    ) {
        if (!PlayerName.isValid(username) || !SERVER_ID.matcher(serverId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed login");
        }

        return verifier.verify(username, serverId, address)
            .map(profile -> ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_JSON)
                .body(profile))
            .defaultIfEmpty(ResponseEntity.noContent()
                .cacheControl(CacheControl.noStore())
                .build());
    }
}
