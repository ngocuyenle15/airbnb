package com.notificationservice.service;

import com.notificationservice.dto.NotificationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

@Service
@Slf4j
public class NotificationStreamService {
    static final int MAX_EMITTERS_PER_USER = 5;

    private final Map<String, Deque<SseEmitter>> emittersByUser = new ConcurrentHashMap<>();
    private final long timeoutMs;
    private final long reconnectTimeMs;

    public NotificationStreamService(
            @Value("${notification.sse.timeout-ms:1800000}") long timeoutMs,
            @Value("${notification.sse.reconnect-time-ms:3000}") long reconnectTimeMs
    ) {
        this.timeoutMs = timeoutMs;
        this.reconnectTimeMs = reconnectTimeMs;
    }

    public SseEmitter subscribe(String userId) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        List<SseEmitter> evicted = new ArrayList<>();
        emittersByUser.compute(userId, (ignored, existing) -> {
            Deque<SseEmitter> deque = existing != null ? existing : new ConcurrentLinkedDeque<>();
            deque.addLast(emitter);
            while (deque.size() > MAX_EMITTERS_PER_USER) {
                SseEmitter oldest = deque.pollFirst();
                if (oldest != null) {
                    evicted.add(oldest);
                }
            }
            return deque;
        });

        evicted.forEach(oldest -> {
            try {
                // Tells the client not to reconnect; a plain close would make it evict the next tab in turn.
                oldest.send(SseEmitter.event().name("evicted").data(Map.of("evicted", true)));
            } catch (IOException | IllegalStateException ex) {
                log.debug("Could not send evicted event for user={}", userId);
            }
            try {
                oldest.complete();
            } catch (IllegalStateException ignored) {
                log.debug("Evicted SSE emitter already completed for user={}", userId);
            }
        });

        Runnable cleanup = () -> remove(userId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ignored -> cleanup.run());

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .reconnectTime(reconnectTimeMs)
                    .data(Map.of("connected", true)));
        } catch (IOException ex) {
            cleanup.run();
            emitter.completeWithError(ex);
        }

        return emitter;
    }

    public void publish(String userId, NotificationResponse notification) {
        sendToUser(userId, SseEmitter.event()
                .id(notification.id())
                .name("notification")
                .data(notification));
    }

    @Scheduled(fixedDelayString = "${notification.sse.heartbeat-ms:15000}")
    public void heartbeat() {
        emittersByUser.forEach((userId, emitters) -> emitters.forEach(emitter ->
                send(userId, emitter, SseEmitter.event()
                        .name("heartbeat")
                        .data(Instant.now().toString()))
        ));
    }

    private void sendToUser(String userId, SseEmitter.SseEventBuilder event) {
        Deque<SseEmitter> emitters = emittersByUser.get(userId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }

        emitters.forEach(emitter -> send(userId, emitter, event));
    }

    private void send(String userId, SseEmitter emitter, SseEmitter.SseEventBuilder event) {
        try {
            emitter.send(event);
        } catch (IOException | IllegalStateException ex) {
            remove(userId, emitter);
            try {
                emitter.complete();
            } catch (IllegalStateException ignored) {
                log.debug("SSE emitter already completed for user={}", userId);
            }
        }
    }

    private void remove(String userId, SseEmitter emitter) {
        emittersByUser.computeIfPresent(userId, (ignored, emitters) -> {
            emitters.remove(emitter);
            return emitters.isEmpty() ? null : emitters;
        });
    }
}
