package dev.slne.surf.authserver;

import dev.slne.surf.authserver.mojang.MojangUnavailableException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers 503 when Mojang is unavailable.
 *
 * <p>authlib shows "authentication servers are down" only for 5xx. It takes any 4xx, including 429,
 * for an invalid session.
 */
@RestControllerAdvice
class MojangUnavailableHandler {

    private static final Logger log = LoggerFactory.getLogger(MojangUnavailableHandler.class);

    @ExceptionHandler
    ResponseEntity<ErrorBody> handle(MojangUnavailableException exception) {
        log.debug("Answering 503", exception);

        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .cacheControl(CacheControl.noStore())
            .body(new ErrorBody(exception.getMessage()));
    }

    /**
     * The part of Mojang's error format that authlib reads.
     */
    record ErrorBody(String errorMessage) {
    }
}
