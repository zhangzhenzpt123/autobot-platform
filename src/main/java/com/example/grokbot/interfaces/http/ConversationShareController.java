package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.share.ConversationShare;
import com.example.grokbot.share.ConversationShareService;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Create / list / revoke read-only conversation share links. */
@RestController
@RequestMapping("/v1/chats")
public class ConversationShareController {

    private final ConversationShareService shares;

    public ConversationShareController(ConversationShareService shares) {
        this.shares = shares;
    }

    @PostMapping("/{conversationId}/share")
    public Mono<ConversationShare> share(@PathVariable String conversationId) {
        return TenantContext.userId().flatMap(userId -> shares.share(userId, conversationId));
    }

    @GetMapping("/{conversationId}/shares")
    public Mono<PageResult<ConversationShare>> list(@PathVariable String conversationId) {
        return TenantContext.userId()
                .flatMapMany(userId -> shares.list(userId, conversationId))
                .collectList().map(PageResult::of);
    }

    @DeleteMapping("/{conversationId}/shares/{token}")
    public Mono<Map<String, Object>> revoke(@PathVariable String conversationId,
            @PathVariable String token) {
        return TenantContext.userId()
                .flatMap(userId -> shares.revoke(userId, conversationId, token)
                        .thenReturn(Map.of("token", token, "deleted", true)));
    }
}
