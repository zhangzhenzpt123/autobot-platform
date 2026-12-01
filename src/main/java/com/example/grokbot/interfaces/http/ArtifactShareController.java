package com.example.grokbot.interfaces.http;

import com.example.grokbot.common.security.TenantContext;
import com.example.grokbot.common.util.PageResult;
import com.example.grokbot.share.ArtifactShare;
import com.example.grokbot.share.ArtifactShareService;
import java.util.Map;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/** Publish one artifact to a shareable URL (local token URL or S3 public URL). */
@RestController
@RequestMapping("/v1/artifacts")
public class ArtifactShareController {

    private final ArtifactShareService shares;

    public ArtifactShareController(ArtifactShareService shares) {
        this.shares = shares;
    }

    @PostMapping("/{artifactId}/share")
    public Mono<ArtifactShare> share(@PathVariable String artifactId,
            @RequestBody(required = false) Map<String, Object> body) {
        String mode = body == null || body.get("mode") == null
                ? null : String.valueOf(body.get("mode"));
        return TenantContext.userId().flatMap(userId -> shares.share(userId, artifactId, mode));
    }

    @GetMapping("/{artifactId}/shares")
    public Mono<PageResult<ArtifactShare>> list(@PathVariable String artifactId) {
        return TenantContext.userId()
                .flatMapMany(userId -> shares.list(userId, artifactId))
                .collectList().map(PageResult::of);
    }

    @DeleteMapping("/{artifactId}/shares/{token}")
    public Mono<Map<String, Object>> revoke(@PathVariable String artifactId,
            @PathVariable String token) {
        return TenantContext.userId()
                .flatMap(userId -> shares.revoke(userId, artifactId, token)
                        .thenReturn(Map.of("token", token, "deleted", true)));
    }
}
