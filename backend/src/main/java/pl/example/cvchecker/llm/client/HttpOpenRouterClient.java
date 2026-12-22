package pl.example.cvchecker.llm.client;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import pl.example.cvchecker.llm.model.ModelInfo;
import pl.example.cvchecker.llm.model.OpenRouterModelList;

/**
 * HTTP implementation of {@link OpenRouterClient} against OpenRouter's OpenAI-compatible API
 * ({@code spring.ai.openai.base-url}, e.g. {@code https://openrouter.ai/api/v1}): the model catalog
 * ({@code GET /models}) and a one-token chat probe ({@code POST /chat/completions}).
 *
 * <p>The picker is limited to {@code cvchecker.openrouter.models} (a comma-separated list of slugs)
 * when set; an empty value exposes the whole text-model catalog.
 */
@Component
public class HttpOpenRouterClient implements OpenRouterClient {

    private static final Logger log = LoggerFactory.getLogger(HttpOpenRouterClient.class);

    private final RestTemplate listRestTemplate;
    private final RestTemplate probeRestTemplate;
    private final String baseUrl;
    private final String apiKey;
    private final List<String> curatedModels;

    public HttpOpenRouterClient(@Value("${spring.ai.openai.base-url}") String baseUrl,
            @Value("${spring.ai.openai.api-key:}") String apiKey,
            @Value("${cvchecker.openrouter.models:}") String curatedModels,
            @Value("${cvchecker.openrouter.connect-timeout:10s}") Duration connectTimeout,
            @Value("${cvchecker.openrouter.list-timeout:15s}") Duration listTimeout,
            @Value("${cvchecker.openrouter.probe-timeout:20s}") Duration probeTimeout) {
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.curatedModels = parseCurated(curatedModels);
        var quick = new SimpleClientHttpRequestFactory();
        quick.setConnectTimeout(connectTimeout);
        quick.setReadTimeout(listTimeout);
        this.listRestTemplate = new RestTemplate(quick);
        var probe = new SimpleClientHttpRequestFactory();
        probe.setConnectTimeout(connectTimeout);
        probe.setReadTimeout(probeTimeout);
        this.probeRestTemplate = new RestTemplate(probe);
    }

    @Override
    public OpenRouterModelList listModels() {
        try {
            ResponseEntity<ModelListResponse> response = listRestTemplate.exchange(
                    baseUrl + "/models", HttpMethod.GET, new HttpEntity<>(authHeaders()), ModelListResponse.class);
            ModelListResponse body = response.getBody();
            if (body == null || body.data() == null) {
                return new OpenRouterModelList(false, List.of());
            }
            List<String> available = body.data().stream()
                    .map(Model::id)
                    .filter(id -> id != null && !id.isBlank())
                    .toList();
            // Keep the curated order (the catalog order is arbitrary); drop slugs OpenRouter no longer lists.
            List<ModelInfo> models = curatedModels.isEmpty()
                    ? available.stream().map(ModelInfo::new).toList()
                    : curatedModels.stream().filter(available::contains).map(ModelInfo::new).toList();
            return new OpenRouterModelList(true, models);
        } catch (Exception e) {
            log.warn("Could not read models from OpenRouter at {}: {}", baseUrl, e.getMessage());
            return new OpenRouterModelList(false, List.of());
        }
    }

    @Override
    public boolean probe(String modelId) {
        try {
            Map<String, Object> body = Map.of(
                    "model", modelId,
                    "messages", List.of(Map.of("role", "user", "content", "ping")),
                    "max_tokens", 1);
            probeRestTemplate.exchange(baseUrl + "/chat/completions", HttpMethod.POST,
                    new HttpEntity<>(body, authHeaders()), String.class);
            return true;
        } catch (Exception e) {
            log.debug("Model probe failed for {}: {}", modelId, e.getMessage());
            return false;
        }
    }

    /** OpenRouter authenticates with a bearer token; an unset key is sent as-is and fails with 401. */
    private HttpHeaders authHeaders() {
        HttpHeaders headers = new HttpHeaders();
        if (apiKey != null && !apiKey.isBlank()) {
            headers.setBearerAuth(apiKey);
        }
        return headers;
    }

    private static List<String> parseCurated(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .toList();
    }

    /** OpenRouter {@code GET /models} envelope: {@code {"data": [{"id": "…"}, …]}}. */
    private record ModelListResponse(List<Model> data) {
    }

    private record Model(String id) {
    }
}
