package pl.example.cvchecker.cv.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Service;

import pl.example.cvchecker.api.dto.CvImprovementState;
import pl.example.cvchecker.api.error.ApiException;
import pl.example.cvchecker.cv.model.CvImprovementStage;
import pl.example.cvchecker.cv.model.CvImprovementUpdatedEvent;
import pl.example.cvchecker.llm.client.LlmAbortedException;
import pl.example.cvchecker.llm.client.LlmInvalidOutputException;
import pl.example.cvchecker.llm.model.CvRewriteResult;
import pl.example.cvchecker.llm.service.CvBuildService;
import pl.example.cvchecker.llm.service.ModelContextService;
import pl.example.cvchecker.pdf.CvPdfRenderer;
import pl.example.cvchecker.storage.model.CvContext;
import pl.example.cvchecker.storage.service.CvContextStore;
import pl.example.cvchecker.storage.service.TempFileStorage;

/**
 * The standalone CV builder per user (docs/API.md §10): rewrites the user's active CV with a
 * user-selected skill list and renders an ATS PDF, fully independent of the analysis flow. Each user
 * keeps one current build at a time; a new build supersedes their previous result and deletes its
 * file. Every stage change is broadcast as {@code cv.improvement.updated} to that user's tabs only.
 */
@Service
public class CvImprovementService {

    private static final Logger log = LoggerFactory.getLogger(CvImprovementService.class);

    /** Bounds for the selected skill list (docs/API.md §10). */
    static final int MAX_SKILLS = 30;
    static final int MAX_SKILL_CHARS = 120;

    private final CvContextStore cvStore;
    private final ModelContextService models;
    private final CvBuildService builder;
    private final CvPdfRenderer renderer;
    private final TempFileStorage storage;
    private final ApplicationEventPublisher events;
    private final ThreadPoolTaskExecutor executor;

    private final Map<String, BuildState> builds = new ConcurrentHashMap<>();

    public CvImprovementService(CvContextStore cvStore, ModelContextService models, CvBuildService builder,
            CvPdfRenderer renderer, TempFileStorage storage, ApplicationEventPublisher events,
            @Qualifier("cvImprovementExecutor") ThreadPoolTaskExecutor executor) {
        this.cvStore = cvStore;
        this.models = models;
        this.builder = builder;
        this.renderer = renderer;
        this.storage = storage;
        this.events = events;
        this.executor = executor;
    }

    /**
     * Validates the request (active CV + ready model + a non-empty, bounded skill list), starts the
     * user's build asynchronously and returns the state (already {@code REWRITING}).
     *
     * @throws ApiException 409 {@code IMPROVEMENT_RUNNING}, 400 {@code IMPROVEMENT_SKILLS_EMPTY} /
     *     {@code IMPROVEMENT_SKILL_TOO_LONG} / {@code IMPROVEMENT_TOO_MANY_SKILLS}, 422 {@code CV_MISSING}
     *     / {@code MODEL_NOT_READY}
     */
    public CvImprovementState start(String userId, List<String> requestedSkills) {
        BuildState state = buildState(userId);
        synchronized (state) {
            if (isRunning(state)) {
                throw new ApiException(409, "IMPROVEMENT_RUNNING", "Build in progress",
                        "A CV build is already running. Wait for it to finish.");
            }
            List<String> selected = normalize(requestedSkills);
            CvContext cv = cvStore.current(userId).orElseThrow(() -> new ApiException(422, "CV_MISSING", "CV missing",
                    "No active CV. Upload the CV first (POST /api/cv)."));
            if (!models.isReady(userId)) {
                throw new ApiException(422, "MODEL_NOT_READY", "Model not ready",
                        "No ready LLM model. Select one (PUT /api/llm/active-model).");
            }
            String model = models.activeModelId(userId);
            String id = UUID.randomUUID().toString();

            Path previous = state.resultFile;
            state.runId = id;
            state.skills = selected;
            state.modelId = model;
            state.startedAt = Instant.now();
            state.finishedAt = null;
            state.errorCode = null;
            state.errorMessage = null;
            state.resultFile = null;
            state.stage = CvImprovementStage.REWRITING;
            deleteQuietly(previous);
            String cvText = cv.extractedText();
            publish(userId, state);

            executor.submit(() -> run(userId, state, cvText, selected, model, id));
            return snapshot(state);
        }
    }

    /** The user's current build state (docs/API.md §10); {@code NONE} until their first build. */
    public CvImprovementState state(String userId) {
        BuildState state = buildState(userId);
        synchronized (state) {
            return snapshot(state);
        }
    }

    /** The user's completed PDF, or a 409/404 through {@link ApiException} (docs/API.md §10). */
    public Path resultPath(String userId) {
        BuildState state = buildState(userId);
        synchronized (state) {
            if (state.stage != CvImprovementStage.COMPLETED) {
                throw new ApiException(409, "NOT_READY", "Build not completed",
                        "The CV build is still running; wait for the COMPLETED stage.");
            }
            if (state.resultFile == null || !Files.exists(state.resultFile)) {
                throw new ApiException(404, "RESULT_NOT_FOUND", "Result file missing",
                        "The improved CV is not available (a newer build may have replaced it).");
            }
            return state.resultFile;
        }
    }

    private void run(String userId, BuildState state, String cvText, List<String> selected, String model, String id) {
        try {
            CvRewriteResult result = builder.build(cvText, selected, model, null);
            changeStage(userId, state, id, CvImprovementStage.RENDERING);
            Path target = storage.cvImprovementPath(id);
            renderer.render(result.document(), target);
            synchronized (state) {
                if (!id.equals(state.runId)) { // superseded by a newer build: drop the stale result
                    deleteQuietly(target);
                    return;
                }
                state.resultFile = target;
                state.stage = CvImprovementStage.COMPLETED;
                state.finishedAt = Instant.now();
            }
            publish(userId, state);
        } catch (Exception e) {
            synchronized (state) {
                if (!id.equals(state.runId)) {
                    return;
                }
                state.stage = CvImprovementStage.FAILED;
                state.finishedAt = Instant.now();
                state.errorCode = errorCodeFor(e);
                state.errorMessage = errorMessageFor(e);
            }
            // Never log CV content (AGENTS.md): only the run id and error.
            log.warn("CV build {} failed for user {}: {}", id, userId, e.toString());
            publish(userId, state);
        }
    }

    private void changeStage(String userId, BuildState state, String id, CvImprovementStage next) {
        synchronized (state) {
            if (!id.equals(state.runId)) {
                return;
            }
            state.stage = next;
        }
        publish(userId, state);
    }

    private static boolean isRunning(BuildState state) {
        return state.stage == CvImprovementStage.REWRITING || state.stage == CvImprovementStage.RENDERING;
    }

    private void publish(String userId, BuildState state) {
        CvImprovementState snapshot;
        synchronized (state) {
            snapshot = snapshot(state);
        }
        events.publishEvent(new CvImprovementUpdatedEvent(userId, snapshot));
    }

    private static CvImprovementState snapshot(BuildState state) {
        boolean ready = state.stage == CvImprovementStage.COMPLETED && state.resultFile != null
                && Files.exists(state.resultFile);
        String resultUrl = ready ? "/api/cv/improvement/result?v=" + state.runId : null;
        return new CvImprovementState(state.stage, state.skills, state.modelId, state.startedAt, state.finishedAt,
                state.errorCode, state.errorMessage, resultUrl);
    }

    private BuildState buildState(String userId) {
        return builds.computeIfAbsent(userId, key -> new BuildState());
    }

    /** Trims, drops blanks and de-duplicates the selection, enforcing the size limits (docs/API.md §10). */
    private static List<String> normalize(List<String> requested) {
        List<String> selected = new ArrayList<>();
        if (requested != null) {
            for (String raw : requested) {
                if (raw == null) {
                    continue;
                }
                String skill = raw.strip();
                if (skill.isEmpty()) {
                    continue;
                }
                if (skill.length() > MAX_SKILL_CHARS) {
                    throw new ApiException(400, "IMPROVEMENT_SKILL_TOO_LONG", "Skill too long",
                            "A selected skill is longer than " + MAX_SKILL_CHARS + " characters.");
                }
                if (!selected.contains(skill)) {
                    selected.add(skill);
                }
            }
        }
        if (selected.isEmpty()) {
            throw new ApiException(400, "IMPROVEMENT_SKILLS_EMPTY", "No skills selected",
                    "Select at least one skill to add to the CV.");
        }
        if (selected.size() > MAX_SKILLS) {
            throw new ApiException(400, "IMPROVEMENT_TOO_MANY_SKILLS", "Too many skills",
                    "Select at most " + MAX_SKILLS + " skills.");
        }
        return selected;
    }

    private static String errorCodeFor(Exception e) {
        if (e instanceof LlmInvalidOutputException) {
            return "LLM_INVALID_OUTPUT";
        }
        if (e instanceof LlmAbortedException) {
            return "LLM_ABORTED";
        }
        return "INTERNAL_ERROR";
    }

    private static String errorMessageFor(Exception e) {
        if (e instanceof LlmInvalidOutputException) {
            return "The model returned an invalid response. Try again.";
        }
        if (e instanceof LlmAbortedException) {
            return "The build was interrupted. Try again.";
        }
        return "The CV could not be built. Try again.";
    }

    private static void deleteQuietly(Path file) {
        if (file == null) {
            return;
        }
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            log.warn("Could not delete a superseded CV build file: {}", e.getMessage());
        }
    }

    /** Mutable per-user build state; every access is guarded by the instance's monitor. */
    private static final class BuildState {
        private CvImprovementStage stage = CvImprovementStage.NONE;
        private List<String> skills = List.of();
        private String modelId;
        private Instant startedAt;
        private Instant finishedAt;
        private String errorCode;
        private String errorMessage;
        private Path resultFile;
        private String runId;
    }
}
