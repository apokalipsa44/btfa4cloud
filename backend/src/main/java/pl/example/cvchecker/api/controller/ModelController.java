package pl.example.cvchecker.api.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import pl.example.cvchecker.api.error.ApiException;
import pl.example.cvchecker.llm.model.ModelState;
import pl.example.cvchecker.llm.service.ModelContextService;
import pl.example.cvchecker.security.CurrentUser;

/**
 * LLM model context (docs/API.md §3). {@code GET /api/llm/models} reports the full state (candidates,
 * active selection, readiness); {@code PUT /api/llm/active-model} switches it.
 */
@RestController
public class ModelController {

    private final ModelContextService models;
    private final CurrentUser currentUser;

    public ModelController(ModelContextService models, CurrentUser currentUser) {
        this.models = models;
        this.currentUser = currentUser;
    }

    /** Model state: candidates, active selection and whether it is ready (docs/API.md §3). */
    @GetMapping("/api/llm/models")
    public ModelState modelState() {
        return models.state(currentUser.id());
    }

    /**
     * Selects the active model and reports the resulting state (docs/API.md §3). OpenRouter serves
     * models remotely, so a switch is safe while an analysis runs — the analysis keeps the model it
     * snapshotted at creation.
     */
    @PutMapping("/api/llm/active-model")
    public ModelState setActiveModel(@RequestBody(required = false) ActiveModelRequest request) {
        String modelId = requireModelId(request == null ? null : request.modelId());
        return models.select(currentUser.id(), modelId);
    }

    /** The contract rejects a missing/blank model id before any OpenRouter call (docs/API.md §3). */
    private static String requireModelId(String modelId) {
        if (modelId == null || modelId.isBlank()) {
            throw new ApiException(400, "MODEL_BLANK", "Model missing",
                    "Provide the id of the model to select.");
        }
        return modelId.trim();
    }

    /** Request body of {@code PUT /api/llm/active-model}: the model id (docs/API.md §3). */
    private record ActiveModelRequest(String modelId) {
    }
}
