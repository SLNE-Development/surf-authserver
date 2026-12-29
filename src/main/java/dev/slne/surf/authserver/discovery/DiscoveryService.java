package dev.slne.surf.authserver.discovery;

import com.github.benmanes.caffeine.cache.Ticker;
import dev.slne.surf.authserver.AuthServerProperties;
import dev.slne.surf.authserver.StaleTolerantCache;
import dev.slne.surf.authserver.mojang.MojangClient;
import dev.slne.surf.authserver.mojang.MojangUnavailableException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriComponentsBuilder;
import reactor.core.publisher.Mono;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Serves the documents a game server loads at startup.
 *
 * <p>Since Minecraft 26.3, authlib takes every endpoint URL from Mojang's discovery document. This
 * class redirects the endpoints the auth server implements to itself and leaves the rest at Mojang.
 */
@Service
class DiscoveryService {

    private static final List<Redirect> REDIRECTS = List.of(
        new Redirect("session", "verify", "/session/minecraft/hasJoined"),
        new Redirect("session", "getProfileById", "/session/minecraft/profile/{profileId}"),
        new Redirect("profiles", "getByName", "/minecraft/profile/lookup/name/{name}"),
        new Redirect("profiles", "getManyByName", "/minecraft/profile/lookup/bulk/byname"),
        new Redirect("authentication", "getPublicKeys", "/publickeys")
    );

    private static final List<String> REQUIRED_KEY_TYPES =
        List.of("profilePropertyKeys", "playerCertificateKeys");

    private final MojangClient mojang;
    private final JsonMapper json;
    private final String publicUrl;
    private final StaleTolerantCache<Document, byte[]> documents;

    DiscoveryService(
        MojangClient mojang,
        JsonMapper json,
        AuthServerProperties properties,
        Ticker ticker
    ) {
        this.mojang = mojang;
        this.json = json;
        this.publicUrl = UriComponentsBuilder.fromUri(properties.publicUrl())
            .build()
            .toUriString()
            .replaceAll("/+$", "");
        this.documents = new StaleTolerantCache<>(properties.profileCache(), ticker);
    }

    Mono<byte[]> discoveryDocument() {
        return documents.get(
            Document.DISCOVERY,
            _ -> mojang.fetchDiscoveryDocument().map(this::redirect)
        );
    }

    Mono<byte[]> publicKeys() {
        return documents.get(
            Document.PUBLIC_KEYS,
            _ -> mojang.fetchPublicKeys().doOnNext(this::requirePublicKeys)
        );
    }

    private byte[] redirect(byte[] mojangDocument) {
        JsonNode document = parse(mojangDocument);
        for (Redirect redirect : REDIRECTS) {
            JsonNode endpoint = document.path("discovery")
                .path(redirect.service())
                .path("endpoints")
                .path(redirect.endpoint());
            if (!(endpoint instanceof ObjectNode endpointObject)) {
                throw new MojangUnavailableException("Mojang's discovery document lacks "
                    + redirect.service() + "/" + redirect.endpoint());
            }

            endpointObject.put("uri", publicUrl + redirect.path());
        }

        return json.writeValueAsBytes(document);
    }

    private void requirePublicKeys(byte[] mojangDocument) {
        JsonNode document = parse(mojangDocument);
        for (String keyType : REQUIRED_KEY_TYPES) {
            if (document.path(keyType).isEmpty()) {
                throw new MojangUnavailableException("Mojang sent no " + keyType);
            }
        }
    }

    private JsonNode parse(byte[] mojangDocument) {
        try {
            return json.readTree(mojangDocument);
        } catch (JacksonException e) {
            throw new MojangUnavailableException("Mojang sent an unreadable document", e);
        }
    }

    private enum Document {
        DISCOVERY,
        PUBLIC_KEYS
    }

    private record Redirect(String service, String endpoint, String path) {
    }
}
