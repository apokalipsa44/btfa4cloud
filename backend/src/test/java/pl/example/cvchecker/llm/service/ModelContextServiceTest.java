package pl.example.cvchecker.llm.service;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

import pl.example.cvchecker.api.error.ApiException;
import pl.example.cvchecker.llm.client.OpenRouterClient;
import pl.example.cvchecker.llm.model.ModelInfo;
import pl.example.cvchecker.llm.model.ModelState;
import pl.example.cvchecker.llm.model.OpenRouterModelList;
import pl.example.cvchecker.sse.model.ModelsUpdatedEvent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Readiness logic and selection semantics of the persistent model context (docs/API.md §3). */
class ModelContextServiceTest {

    private static final String USER = "dev-user";

    private static final String BASE = "https://openrouter.ai/api/v1";

    private final OpenRouterClient client = mock(OpenRouterClient.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ModelContextService service = new ModelContextService(client, events, BASE);

    private static List<ModelInfo> models() {
        return List.of(new ModelInfo("qwen/iq3_s.gguf"), new ModelInfo("gemma-4-e4b"));
    }

    @Test
    void unreachableReportsReadyFalseWithReason() {
        when(client.listModels()).thenReturn(new OpenRouterModelList(false, List.of()));

        ModelState state = service.state(USER);

        assertThat(state.ready()).isFalse();
        assertThat(state.reason()).contains("OpenRouter unreachable");
        assertThat(state.models()).isEmpty();
    }

    @Test
    void nothingSelectedReportsNoModelSelected() {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));

        ModelState state = service.state(USER);

        assertThat(state.ready()).isFalse();
        assertThat(state.reason()).isEqualTo("No model selected");
        assertThat(state.activeModelId()).isNull();
    }

    @Test
    void selectedButNoLongerListedReportsNotAvailable() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));
        service.select(USER, "gemma-4-e4b");
        // The catalog changed and no longer lists the selected model.
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, List.of(new ModelInfo("qwen/iq3_s.gguf"))));

        ModelState state = service.state(USER);

        assertThat(state.ready()).isFalse();
        assertThat(state.reason()).isEqualTo("The selected model is not available");
    }

    @Test
    void silentModelReportsDidNotAnswer() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));
        service.select(USER, "qwen/iq3_s.gguf");
        when(client.probe("qwen/iq3_s.gguf")).thenReturn(false);

        ModelState state = service.state(USER);

        assertThat(state.ready()).isFalse();
        assertThat(state.reason()).isEqualTo("OpenRouter did not answer");
    }

    @Test
    void readyWhenAvailableAndAnswering() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));
        service.select(USER, "qwen/iq3_s.gguf");
        when(client.probe("qwen/iq3_s.gguf")).thenReturn(true);

        ModelState state = service.state(USER);

        assertThat(state.ready()).isTrue();
        assertThat(state.reason()).isNull();
        assertThat(state.activeModelId()).isEqualTo("qwen/iq3_s.gguf");
    }

    @Test
    void selectRecordsAndProbes() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));

        ModelState state = service.select(USER, "qwen/iq3_s.gguf");

        verify(events).publishEvent(new ModelsUpdatedEvent(USER, "qwen/iq3_s.gguf"));
        assertThat(state.activeModelId()).isEqualTo("qwen/iq3_s.gguf");
    }

    @Test
    void selectRecordsEvenWhenUnreachable() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(false, List.of()));

        ModelState state = service.select(USER, "qwen/iq3_s.gguf");

        assertThat(state.activeModelId()).isEqualTo("qwen/iq3_s.gguf");
        assertThat(state.ready()).isFalse();
        assertThat(state.reason()).contains("OpenRouter unreachable");
    }

    @Test
    void blankSelectionThrowsModelBlank() {
        assertThatThrownBy(() -> service.select(USER, "  ")).isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException ex = (ApiException) e;
                    assertThat(ex.status()).isEqualTo(400);
                    assertThat(ex.code()).isEqualTo("MODEL_BLANK");
                });
    }

    @Test
    void unknownSelectionThrowsModelNotFound() {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));

        assertThatThrownBy(() -> service.select(USER, "bogus/model.gguf")).isInstanceOf(ApiException.class)
                .satisfies(e -> {
                    ApiException ex = (ApiException) e;
                    assertThat(ex.status()).isEqualTo(400);
                    assertThat(ex.code()).isEqualTo("MODEL_NOT_FOUND");
                });
    }

    @Test
    void isReadyMirrorsState() throws Exception {
        when(client.listModels()).thenReturn(new OpenRouterModelList(true, models()));
        service.select(USER, "qwen/iq3_s.gguf");
        when(client.probe("qwen/iq3_s.gguf")).thenReturn(true);

        assertThat(service.isReady(USER)).isTrue();
    }
}
