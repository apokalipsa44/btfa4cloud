package pl.example.cvchecker.llm.client;
import pl.example.cvchecker.llm.model.OpenRouterModelList;
import pl.example.cvchecker.llm.service.ModelContextService;

/**
 * Thin facade over OpenRouter's HTTP API (docs/API.md §3). Split from {@link ModelContextService}
 * so the service logic (state + selection) is unit-testable without a live server.
 */
public interface OpenRouterClient {

    /** Lists the text/chat models OpenRouter offers. Never throws for an unreachable server. */
    OpenRouterModelList listModels();

    /** One-token chat completion to check the selected model actually answers (docs/API.md §3). */
    boolean probe(String modelId);
}
