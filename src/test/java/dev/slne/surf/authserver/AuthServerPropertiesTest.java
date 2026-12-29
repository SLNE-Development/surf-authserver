package dev.slne.surf.authserver;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.slne.surf.authserver.AuthServerProperties.Mojang;
import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;

class AuthServerPropertiesTest {

    private static final URI ANY_URL = URI.create("http://localhost");

    @Test
    void rejectsAnIpv6SourceAddress() throws Exception {
        var addresses = List.of(InetAddress.getByName("127.0.0.1"), InetAddress.getByName("::1"));

        assertThatThrownBy(() -> new Mojang(ANY_URL, ANY_URL, ANY_URL, 75, addresses))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("IPv4");
    }
}
