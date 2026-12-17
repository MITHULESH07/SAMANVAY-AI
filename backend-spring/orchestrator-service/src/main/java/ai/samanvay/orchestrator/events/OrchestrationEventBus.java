package ai.samanvay.orchestrator.events;

import ai.samanvay.common.util.IdGenerator;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

@Component
public class OrchestrationEventBus {

    private final Map<String, CopyOnWriteArrayList<Map<String, Object>>> history = new ConcurrentHashMap<>();
    private final Map<String, CopyOnWriteArrayList<SseEmitter>> subscribers = new ConcurrentHashMap<>();
    private final Map<String, ScheduledFuture<?>> cleanupTasks = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "sse-cleanup");
        t.setDaemon(true);
        return t;
    });

    public Map<String, Object> emitEvent(String requestId, Map<String, Object> event) {
        if (requestId == null || requestId.isBlank() || event == null) return event;
        Map<String, Object> enriched = new LinkedHashMap<>();
        enriched.put("requestId", requestId);
        enriched.put("timestamp", event.getOrDefault("timestamp", IdGenerator.nowIso()));
        enriched.putAll(event);

        history.computeIfAbsent(requestId, k -> new CopyOnWriteArrayList<>()).add(enriched);

        CopyOnWriteArrayList<SseEmitter> emitters = subscribers.get(requestId);
        if (emitters != null) {
            String eventType = String.valueOf(enriched.getOrDefault("type", "message"));
            for (SseEmitter emitter : emitters) {
                try {
                    emitter.send(SseEmitter.event().name(eventType).data(enriched));
                } catch (IOException | IllegalStateException e) {
                    emitters.remove(emitter);
                }
            }
        }
        return enriched;
    }

    public SseEmitter subscribe(String requestId) {
        ScheduledFuture<?> scheduled = cleanupTasks.remove(requestId);
        if (scheduled != null) scheduled.cancel(false);

        SseEmitter emitter = new SseEmitter(0L);
        CopyOnWriteArrayList<SseEmitter> list = subscribers.computeIfAbsent(requestId, k -> new CopyOnWriteArrayList<>());
        list.add(emitter);

        emitter.onCompletion(() -> list.remove(emitter));
        emitter.onTimeout(() -> list.remove(emitter));
        emitter.onError(e -> list.remove(emitter));

        try {
            emitter.send(SseEmitter.event().comment("keep-alive"));
        } catch (IOException ignored) {}

        List<Map<String, Object>> past = history.get(requestId);
        if (past != null) {
            for (Map<String, Object> ev : past) {
                try {
                    String eventType = String.valueOf(ev.getOrDefault("type", "message"));
                    emitter.send(SseEmitter.event().name(eventType).data(ev));
                } catch (IOException | IllegalStateException e) {
                    list.remove(emitter);
                    break;
                }
            }
        }
        return emitter;
    }

    public List<Map<String, Object>> getEvents(String requestId) {
        return history.getOrDefault(requestId, new CopyOnWriteArrayList<>());
    }

    public void cleanup(String requestId, long delayMs) {
        if (requestId == null) return;
        ScheduledFuture<?> prev = cleanupTasks.get(requestId);
        if (prev != null) prev.cancel(false);

        ScheduledFuture<?> next = scheduler.schedule(() -> {
            history.remove(requestId);
            CopyOnWriteArrayList<SseEmitter> emitters = subscribers.remove(requestId);
            if (emitters != null) {
                for (SseEmitter e : emitters) {
                    try { e.complete(); } catch (Exception ignored) {}
                }
            }
            cleanupTasks.remove(requestId);
        }, delayMs, TimeUnit.MILLISECONDS);
        cleanupTasks.put(requestId, next);
    }
}
