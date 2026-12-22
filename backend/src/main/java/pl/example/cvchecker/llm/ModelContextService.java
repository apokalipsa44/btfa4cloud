package pl.example.cvchecker.llm;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import pl.example.cvchecker.api.ApiException;
import pl.example.cvchecker.sse.ModelsUpdatedEvent;

/**
 * The persistent model context (docs/API.md §3): the active model id the analyses snapshot, plus
 * readiness computed from OpenRouter's model catalog and a one-token probe. "Ready" means the
 * backend can actually use the model — active id set, present in the catalog, and the model answers.
 */
@Service
public class ModelContextService {

    private final OpenRouterClient client;
    private final ApplicationEventPublisher events;
    private final String baseUrl;

    private volatile String activeModelId;

    public ModelContextService(OpenRouterClient client, ApplicationEventPublisher events,
            @Value("${spring.ai.openai.base-url}") String baseUrl) {
        this.client = client;
        this.events = events;
        this.baseUrl = baseUrl;
    }

    /** The active model id, or {@code null} when none was ever selected. */
    public String activeModelId() {
        return activeModelId;
    }

    /** Whether a new analysis may start right now (docs/API.md §3). */
    public boolean isReady() {
        return state().ready();
    }

    /** Current model state: candidates, active selection, and whether it is usable right now. */
    public ModelState state() {
        return stateFrom(client.listModels());
    }

    /**
     * Selects the active model and broadcasts {@code models.updated}. A selection is recorded even
     * when OpenRouter is down — the returned state reports {@code ready:false} with a reason instead
     * of crashing.
     *
     * @throws ApiException {@code MODEL_BLANK} when the id is blank, {@code MODEL_NOT_FOUND} when the
     *     id is not among the models OpenRouter lists (and it answered)
     */
    public ModelState select(String modelId) {
        String model = modelId == null ? "" : modelId.trim();
        if (model.isBlank()) {
            throw new ApiException(400, "MODEL_BLANK", "Model missing",
                    "Provide the id of the model to select.");
        }
        OpenRouterModelList list = client.listModels();
        if (list.reachable() && list.models().stream().noneMatch(m -> m.id().equals(model))) {
            throw new ApiException(400, "MODEL_NOT_FOUND", "Model not found",
                    "OpenRouter does not know the model \"" + model + "\".");
        }
        this.activeModelId = model;
        events.publishEvent(new ModelsUpdatedEvent(this.activeModelId));
        // Reuse the catalog we just fetched instead of paying for a second (large) GET /models.
        return stateFrom(list);
    }

    private ModelState stateFrom(OpenRouterModelList list) {
        if (!list.reachable()) {
            return new ModelState(List.of(), activeModelId, false,
                    "OpenRouter unreachable at " + baseUrl + ". Check OPENROUTER_API_KEY and the network.");
        }
        String active = activeModelId;
        if (active == null || active.isBlank()) {
            return new ModelState(list.models(), null, false, "No model selected");
        }
        if (list.models().stream().noneMatch(m -> m.id().equals(active))) {
            return new ModelState(list.models(), active, false, "The selected model is not available");
        }
        if (!client.probe(active)) {
            return new ModelState(list.models(), active, false, "OpenRouter did not answer");
        }
        return new ModelState(list.models(), active, true, null);
    }
}
