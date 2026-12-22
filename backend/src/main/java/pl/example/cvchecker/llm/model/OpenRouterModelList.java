package pl.example.cvchecker.llm.model;

import java.util.List;

/**
 * Result of OpenRouter's {@code GET /api/v1/models}: whether the server answered at all, and — when
 * it did — the text/chat models it offers. The {@code reachable} flag lets the service report an
 * unreachable server instead of guessing.
 */
public record OpenRouterModelList(boolean reachable, List<ModelInfo> models) {
}
