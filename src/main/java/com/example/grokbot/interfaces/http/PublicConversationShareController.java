package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.error.NotFoundException;
import com.example.grokbot.share.ConversationShareService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Public read-only conversation page. */
@RestController
public class PublicConversationShareController {

    private final ConversationShareService shares;

    public PublicConversationShareController(ConversationShareService shares) {
        this.shares = shares;
    }

    @GetMapping(value = "/share/chat/{token}", produces = MediaType.TEXT_HTML_VALUE)
    public Mono<ResponseEntity<String>> page(@PathVariable String token) {
        return shares.renderHtml(token)
                .switchIfEmpty(Mono.error(new NotFoundException("conversation share", token)))
                .map(html -> ResponseEntity.ok()
                        .contentType(MediaType.TEXT_HTML)
                        .header("X-Content-Type-Options", "nosniff")
                        .header("Content-Security-Policy",
                                "default-src 'none'; style-src 'unsafe-inline'; "
                                        + "img-src data: https:; base-uri 'none'; "
                                        + "form-action 'none'")
                        .body(html));
    }
}
