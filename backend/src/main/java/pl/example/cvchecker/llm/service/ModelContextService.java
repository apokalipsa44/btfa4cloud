package pl.example.cvchecker.llm.service;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import pl.example.cvchecker.api.error.ApiException;
import pl.example.cvchecker.llm.client.OpenRouterClient;
import pl.example.cvchecker.llm.model.ModelState;
import pl.example.cvchecker.llm.model.OpenRouterModelList;
import pl.example.cvchecker.sse.model.ModelsUpdatedEvent;

/**
 * The persistent model context per user (docs/API.md §3): the active model id the user's analyses
 * snapshot, plus readiness computed from OpenRouter's model catalog and a one-token probe. "Ready"
 * means the backend can actually use the model — active id set, present in the catalog, and the model
 * answers. The catalog is shared; only the active selection is per user.
 */
@Service
public class ModelContextService {

    private final OpenRouterClient client;
    private final ApplicationEventPublisher events;
    private final String baseUrl;
    private final Map<String, String> activeModelByUser = new ConcurrentHashMap<>();

    public ModelContextService(OpenRouterClient client, ApplicationEventPublisher events,
            @Value("${spring.ai.openai.base-url}") String baseUrl) {
        this.client = client;
        this.events = events;
        this.baseUrl = baseUrl;
    }

    /** The user's active model id, or {@code null} when they never selected one. */
    public String activeModelId(String userId) {
        return activeModelByUser.get(userId);
    }

    /** Whether the user may start a new analysis right now (docs/API.md §3). */
    public boolean isReady(String userId) {
        return state(userId).ready();
    }

    /** The user's current model state: candidates, active selection, and whether it is usable now. */
    public ModelState state(String userId) {
        return stateFrom(userId, client.listModels());
    }

    /**
     * Selects the user's active model and broadcasts {@code models.updated} to that user. A selection
     * is recorded even when OpenRouter is down — the returned state reports {@code ready:false} with a
     * reason instead of crashing.
     *
     * @throws ApiException {@code MODEL_BLANK} when the id is blank, {@code MODEL_NOT_FOUND} when the
     *     id is not among the models OpenRouter lists (and it answered)
     */
    public ModelState select(String userId, String modelId) {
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
        activeModelByUser.put(userId, model);
        events.publishEvent(new ModelsUpdatedEvent(userId, model));
        // Reuse the catalog we just fetched instead of paying for a second (large) GET /models.
        return stateFrom(userId, list);
    }

    private ModelState stateFrom(String userId, OpenRouterModelList list) {
        if (!list.reachable()) {
            return new ModelState(List.of(), activeModelId(userId), false,
                    "OpenRouter unreachable at " + baseUrl + ". Check OPENROUTER_API_KEY and the network.");
        }
        String active = activeModelId(userId);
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
