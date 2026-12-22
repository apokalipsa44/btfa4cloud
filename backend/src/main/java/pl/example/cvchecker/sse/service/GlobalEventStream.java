package pl.example.cvchecker.sse.service;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import jakarta.annotation.PreDestroy;

import pl.example.cvchecker.analysis.model.AnalysisDeletedEvent;
import pl.example.cvchecker.analysis.model.AnalysisOutputEvent;
import pl.example.cvchecker.analysis.model.AnalysisUpdatedEvent;
import pl.example.cvchecker.cv.model.CvImprovementUpdatedEvent;
import pl.example.cvchecker.sse.model.CvUpdatedEvent;
import pl.example.cvchecker.sse.model.ModelsUpdatedEvent;

/**
 * The single SSE stream behind {@code GET /api/events} (docs/API.md §7), scoped per user: one emitter
 * per open tab, and every frame is delivered only to the emitters of the user it belongs to.
 *
 * <p>Events carry a global, monotonically increasing numeric {@code id}. A bounded replay buffer
 * ({@code cvchecker.events.replay-buffer}, default 1000) lets a reconnecting client catch up: it sends
 * {@code Last-Event-ID} and receives every buffered event for its user after it, then continues live.
 * A connect <em>without</em> {@code Last-Event-ID} gets live events only, because the client already
 * loaded full state over REST.
 *
 * <p>Id assignment, buffering and fan-out all run under one lock, and subscriber registration runs
 * under the same lock, so a subscriber can never miss or duplicate an event: it either appears in the
 * replay tail or is delivered live, never both. The stream never closes for terminal states — the
 * client learns about removals from {@code analysis.deleted}.
 */
@Component
public class GlobalEventStream {

    private static final Logger log = LoggerFactory.getLogger(GlobalEventStream.class);

    /** One buffered/streamed frame: assigned id, owning user, SSE event name, pre-serialized JSON. */
    private record Frame(long id, String userId, String name, String json) {}

    /** Serializes id assignment, buffer mutation and every send, so replay and live dispatch never race. */
    private final Object lock = new Object();

    private final Map<String, CopyOnWriteArrayList<SseEmitter>> emittersByUser = new ConcurrentHashMap<>();
    private final ArrayDeque<Frame> replay = new ArrayDeque<>();
    private final int replayBufferSize;
    private final ObjectMapper mapper;
    private final ScheduledExecutorService heartbeatScheduler;

    private long sequence;

    public GlobalEventStream(ObjectMapper mapper,
            @Value("${cvchecker.events.replay-buffer:1000}") int replayBufferSize,
            @Value("${cvchecker.sse.heartbeat-interval:15s}") Duration heartbeatInterval) {
        this.mapper = mapper;
        this.replayBufferSize = Math.max(1, replayBufferSize);
        var scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "events-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
        this.heartbeatScheduler = scheduler;
        long millis = Math.max(1L, heartbeatInterval.toMillis());
        scheduler.scheduleAtFixedRate(this::sendHeartbeats, millis, millis, TimeUnit.MILLISECONDS);
    }

    /**
     * Registers one client connection for {@code userId}. {@code lastEventId} is the value of the
     * {@code Last-Event-ID} header, or {@code null} for a fresh connection (live events only). If
     * given, every buffered event for this user with a greater id is replayed before returning.
     */
    public SseEmitter subscribe(String userId, Long lastEventId) {
        SseEmitter emitter = new SseEmitter(0L); // no timeout: the workspace lives as long as the tab
        synchronized (lock) {
            emittersByUser.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(emitter);
            if (lastEventId != null) {
                for (Frame frame : replay) {
                    if (!frame.userId().equals(userId) || frame.id() <= lastEventId) {
                        continue;
                    }
                    if (!send(emitter, frame)) {
                        removeEmitter(userId, emitter);
                        return emitter; // client already gone: stop the replay
                    }
                }
            }
        }
        emitter.onCompletion(() -> removeEmitter(userId, emitter));
        emitter.onError(error -> removeEmitter(userId, emitter));
        emitter.onTimeout(() -> {
            removeEmitter(userId, emitter);
            emitter.complete();
        });
        return emitter;
    }

    @EventListener
    public void onAnalysisUpdated(AnalysisUpdatedEvent event) {
        publish(event.userId(), "analysis.updated", event.summary());
    }

    @EventListener
    public void onAnalysisDeleted(AnalysisDeletedEvent event) {
        publish(event.userId(), "analysis.deleted", Map.of("analysisId", event.analysisId()));
    }

    @EventListener
    public void onAnalysisOutput(AnalysisOutputEvent event) {
        publishTransient(event.userId(), "analysis.output",
                Map.of("analysisId", event.analysisId(), "stage", event.stage(), "delta", event.delta()));
    }

    @EventListener
    public void onModelsUpdated(ModelsUpdatedEvent event) {
        publish(event.userId(), "models.updated", Map.of());
    }

    @EventListener
    public void onCvUpdated(CvUpdatedEvent event) {
        publish(event.userId(), "cv.updated", Map.of());
    }

    @EventListener
    public void onCvImprovementUpdated(CvImprovementUpdatedEvent event) {
        publish(event.userId(), "cv.improvement.updated", event.state());
    }

    @PreDestroy
    void shutdownHeartbeat() {
        heartbeatScheduler.shutdownNow();
    }

    /** Assigns the next global id, buffers the frame, and fans it out to the owner's connections. */
    void publish(String userId, String name, Object data) {
        String json = serialize(name, data);
        synchronized (lock) {
            Frame frame = new Frame(++sequence, userId, name, json);
            replay.addLast(frame);
            while (replay.size() > replayBufferSize) {
                replay.removeFirst();
            }
            dispatch(userId, frame);
        }
    }

    /**
     * Fans a transient frame out to the owner's connections without buffering it and without an SSE
     * id. Live LLM output is useful only while it is being generated: a reconnect must not replay it,
     * and it must not advance {@code Last-Event-ID} past the buffered state events.
     */
    void publishTransient(String userId, String name, Object data) {
        String json = serialize(name, data);
        synchronized (lock) {
            List<SseEmitter> emitters = emittersByUser.get(userId);
            if (emitters == null || emitters.isEmpty()) {
                return;
            }
            for (SseEmitter emitter : new ArrayList<>(emitters)) {
                if (!sendTransient(emitter, name, json)) {
                    removeEmitter(userId, emitter);
                }
            }
        }
    }

    /** Writes one id-less SSE frame; returns false when the client has gone away. */
    private boolean sendTransient(SseEmitter emitter, String name, String json) {
        try {
            emitter.send(SseEmitter.event().name(name).data(json, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException e) {
            log.debug("Global SSE client disconnected");
            return false;
        }
    }

    /** Sends one pre-built frame to the owner's subscribers, dropping the ones that disconnected. */
    private void dispatch(String userId, Frame frame) {
        List<SseEmitter> emitters = emittersByUser.get(userId);
        if (emitters == null || emitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : new ArrayList<>(emitters)) {
            if (!send(emitter, frame)) {
                removeEmitter(userId, emitter);
            }
        }
    }

    /** Heartbeat: a named {@code ping} event (not buffered, not replayed) to keep proxies awake. */
    private void sendHeartbeats() {
        synchronized (lock) {
            if (emittersByUser.isEmpty()) {
                return;
            }
            Frame ping = new Frame(++sequence, null, "ping", "{}");
            for (Map.Entry<String, CopyOnWriteArrayList<SseEmitter>> entry : emittersByUser.entrySet()) {
                for (SseEmitter emitter : new ArrayList<>(entry.getValue())) {
                    if (!send(emitter, ping)) {
                        removeEmitter(entry.getKey(), emitter);
                    }
                }
            }
        }
    }

    /** Writes one SSE frame; returns false when the client has gone away. */
    private boolean send(SseEmitter emitter, Frame frame) {
        try {
            emitter.send(SseEmitter.event()
                    .id(Long.toString(frame.id()))
                    .name(frame.name())
                    .data(frame.json(), MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException e) {
            log.debug("Global SSE client disconnected");
            return false;
        }
    }

    private void removeEmitter(String userId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> emitters = emittersByUser.get(userId);
        if (emitters == null) {
            return;
        }
        emitters.remove(emitter);
        if (emitters.isEmpty()) {
            emittersByUser.remove(userId, emitters);
        }
    }

    private String serialize(String name, Object data) {
        try {
            return mapper.writeValueAsString(data);
        } catch (JacksonException e) {
            throw new IllegalStateException("Cannot serialize SSE payload for event " + name, e);
        }
    }
}
