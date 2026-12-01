package com.example.grokbot.interfaces.http;

import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Convenience redirect so the integration/test console is reachable at /console and /. */
@RestController
public class ConsoleController {

    @GetMapping("/console")
    public Mono<ResponseEntity<Void>> console() {
        return Mono.just(ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create("/"))
                .build());
    }
}
