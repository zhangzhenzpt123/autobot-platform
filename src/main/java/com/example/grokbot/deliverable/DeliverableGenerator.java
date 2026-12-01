package com.example.grokbot.deliverable;

import reactor.core.publisher.Mono;

/** Renders a deliverable document from a title/prompt/content pair. */
public interface DeliverableGenerator {

    Mono<DeliverableDocument> generate(DeliverableRequest request);
}
