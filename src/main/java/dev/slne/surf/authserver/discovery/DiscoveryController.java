package dev.slne.surf.authserver.discovery;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

@RestController
class DiscoveryController {

    private final DiscoveryService discovery;

    DiscoveryController(DiscoveryService discovery) {
        this.discovery = discovery;
    }

    @GetMapping("/minecraft/client")
    Mono<ResponseEntity<byte[]>> discoveryDocument() {
        return respond(discovery.discoveryDocument());
    }

    @GetMapping("/publickeys")
    Mono<ResponseEntity<byte[]>> publicKeys() {
        return respond(discovery.publicKeys());
    }

    private static Mono<ResponseEntity<byte[]>> respond(Mono<byte[]> document) {
        return document.map(body -> ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_JSON)
            .body(body));
    }
}
