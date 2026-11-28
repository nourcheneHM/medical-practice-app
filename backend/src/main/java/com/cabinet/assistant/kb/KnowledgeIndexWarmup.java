package com.cabinet.assistant.kb;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import com.cabinet.assistant.AssistantProperties;

/**
 * Builds the index in the background after startup, so the first question is fast. If the model server is down,
 * startup is not affected: the index is built on the first question instead.
 */
@Component
class KnowledgeIndexWarmup {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexWarmup.class);

    private final KnowledgeIndex index;
    private final AssistantProperties props;

    KnowledgeIndexWarmup(KnowledgeIndex index, AssistantProperties props) {
        this.index = index;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    void warmUp() {
        if (!props.enabled()) {
            return;
        }
        Thread.ofVirtual().name("assistant-index-warmup").start(() -> {
            try {
                index.ensureBuilt();
            } catch (RuntimeException e) {
                log.warn("Assistant index not built at startup ({}). It will be built on the first question.", e.getMessage());
            }
        });
    }
}
