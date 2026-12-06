package com.cogniatlas.agent;

import com.cogniatlas.domain.AgentModels.AgentRunView;
import com.cogniatlas.domain.AgentModels.AgentStepView;
import com.cogniatlas.domain.AgentModels.SseEventPayload;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Thread-safe SSE registry supporting reconnect replay from persisted steps
 * and strict lifecycle cleanup on completion/timeout/error to prevent memory leaks.
 */
@Component
public class SseBroadcaster {

    private static final long SSE_TIMEOUT_MS = 180_000L;

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public SseEmitter subscribe(String runId, AgentRunView currentState) {
        SseEmitter emitter = new SseEmitter(SSE_TIMEOUT_MS);
        emitters.computeIfAbsent(runId, k -> new CopyOnWriteArrayList<>()).add(emitter);

        Runnable cleanup = () -> remove(runId, emitter);
        emitter.onCompletion(cleanup);
        emitter.onTimeout(cleanup);
        emitter.onError(ex -> cleanup.run());

        // Replay persisted steps immediately so reconnecting clients never miss history
        if (currentState != null) {
            for (AgentStepView step : currentState.steps()) {
                sendSafe(runId, emitter, new SseEventPayload(
                        "step", runId, currentState.status(), step, step.summary(), step.createdAt()
                ));
            }
            if (isTerminal(currentState.status())) {
                sendSafe(runId, emitter, new SseEventPayload(
                        "FAILED".equals(currentState.status()) ? "error" : "complete",
                        runId, currentState.status(), null,
                        currentState.errorMessage() != null ? currentState.errorMessage() : "编排完成，等待确认",
                        Instant.now()
                ));
                emitter.complete();
            }
        }
        return emitter;
    }

    public void publishStep(String runId, String status, AgentStepView step) {
        broadcast(runId, new SseEventPayload("step", runId, status, step, step.summary(), Instant.now()), false);
    }

    public void publishComplete(String runId, String status, String message) {
        broadcast(runId, new SseEventPayload("complete", runId, status, null, message, Instant.now()), true);
    }

    public void publishError(String runId, String message) {
        broadcast(runId, new SseEventPayload("error", runId, "FAILED", null, message, Instant.now()), true);
    }

    private void broadcast(String runId, SseEventPayload payload, boolean completeAfter) {
        List<SseEmitter> list = emitters.get(runId);
        if (list == null || list.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : list) {
            boolean ok = sendSafe(runId, emitter, payload);
            if (ok && completeAfter) {
                try {
                    emitter.complete();
                } catch (Exception ignored) {
                    remove(runId, emitter);
                }
            }
        }
        if (completeAfter) {
            emitters.remove(runId);
        }
    }

    private boolean sendSafe(String runId, SseEmitter emitter, SseEventPayload payload) {
        try {
            emitter.send(SseEmitter.event()
                    .name(payload.eventType())
                    .data(payload));
            return true;
        } catch (IOException | IllegalStateException e) {
            remove(runId, emitter);
            return false;
        }
    }

    private void remove(String runId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> list = emitters.get(runId);
        if (list != null) {
            list.remove(emitter);
            if (list.isEmpty()) {
                emitters.remove(runId, list);
            }
        }
    }

    private boolean isTerminal(String status) {
        return "AWAITING_CONFIRM".equals(status) || "CONFIRMED".equals(status) || "FAILED".equals(status);
    }
}
