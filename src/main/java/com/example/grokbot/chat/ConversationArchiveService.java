package com.example.grokbot.chat;

import com.example.grokbot.artifact.domain.Artifact;
import java.util.List;
import reactor.core.publisher.Mono;

/** Collects and packages every artifact produced in one conversation. */
public interface ConversationArchiveService {

    Mono<List<Artifact>> artifacts(String userId, String conversationId);

    Mono<Archive> archive(String userId, String conversationId);

    record Archive(String fileName, byte[] content, int artifactCount) {
    }
}
