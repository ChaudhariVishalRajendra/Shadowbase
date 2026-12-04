package com.infotact.shadowbase.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Manages Server-Sent Events (SSE) subscriptions to stream live CDC SQL generation
 * and shadow replay errors directly to connected React ErrorTerminal clients.
 */
@Service
@Slf4j
public class ReplayStreamService {

    private static final long SSE_TIMEOUT_MS = 0L;
    private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();

    public SseEmitter subscribe() {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitters.add(emitter);

        emitter.onCompletion(() -> emitters.remove(emitter));
        emitter.onTimeout(() -> {
            emitter.complete();
            emitters.remove(emitter);
        });
        emitter.onError(ex -> emitters.remove(emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data(Map.of(
                            "status", "CONNECTED",
                            "message", "Subscribed to ShadowBase real-time replay SSE stream.",
                            "timestamp", System.currentTimeMillis()
                    )));
        } catch (IOException ex) {
            emitters.remove(emitter);
            log.debug("Failed to send initial SSE connected event: {}", ex.getMessage());
        }

        log.info("SSE client subscribed (active subscribers: {})", emitters.size());
        return emitter;
    }

    public void broadcastEvent(String eventName, Map<String, Object> payload) {
        if (emitters.isEmpty()) {
            return;
        }

        for (SseEmitter emitter : emitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name(eventName)
                        .data(payload));
            } catch (Exception ex) {
                emitters.remove(emitter);
                log.debug("Removed disconnected SSE client: {}", ex.getMessage());
            }
        }
    }

    public int getActiveSubscriberCount() {
        return emitters.size();
    }
}
