package dev.slne.surf.authserver;

import com.github.benmanes.caffeine.cache.Ticker;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthServerProperties.class)
@ImportRuntimeHints(CaffeineHints.class)
public class AuthServerApplication {

    static void main(String[] args) {
        SpringApplication.run(AuthServerApplication.class, args);
    }

    @Bean
    Ticker ticker() {
        return Ticker.systemTicker();
    }
}
