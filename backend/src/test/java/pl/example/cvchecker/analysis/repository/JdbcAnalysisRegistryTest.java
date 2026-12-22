package pl.example.cvchecker.analysis.repository;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import tools.jackson.databind.json.JsonMapper;

import pl.example.cvchecker.analysis.model.Analysis;
import pl.example.cvchecker.analysis.model.AnalysisDeletedEvent;
import pl.example.cvchecker.analysis.model.AnalysisStage;
import pl.example.cvchecker.llm.model.Evaluation;
import pl.example.cvchecker.llm.model.Priority;
import pl.example.cvchecker.llm.model.Suggestion;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * PostgreSQL persistence for the analysis registry (docs/API.md §8): write-through CRUD, restore
 * across a simulated restart, and the restart-interrupted → FAILED/retryable rule. Runs against a
 * throwaway PostgreSQL container and is skipped when Docker is unavailable.
 */
@Testcontainers(disabledWithoutDocker = true)
class JdbcAnalysisRegistryTest {

    private static final String USER = "dev-user";

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    private final List<Object> published = new ArrayList<>();
    private final ApplicationEventPublisher events = published::add;

    private JdbcTemplate jdbc;
    private JdbcAnalysisRegistry registry;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS analyses"); // the registry recreates it below
        registry = newRegistry();
    }

    private JdbcAnalysisRegistry newRegistry() {
        return new JdbcAnalysisRegistry(jdbc, JsonMapper.builder().build(), events);
    }

    private static Analysis analysis(String id) {
        return new Analysis(USER, id, "cv.pdf", "Jan Kowalski, Java", "Senior Java Developer", "qwen/iq3_s.gguf");
    }

    private static Evaluation evaluation() {
        return new Evaluation("Acme", "Senior Java Developer", List.of(), 58, List.of("Java"), List.of("Kubernetes"),
                List.of(new Suggestion("Skills", "Missing K8s", "Group container skills", "Docker",
                        "Docker, Kubernetes (basics)", Priority.HIGH, false)),
                "Solid match.", "Payment APIs in Java on a small team.");
    }

    @Test
    void analysesAreScopedToTheirUser() {
        registry.create(new Analysis("user-a", "a1", "cv.pdf", "cv", "job", "qwen"));
        registry.create(new Analysis("user-b", "b1", "cv.pdf", "cv", "job", "qwen"));

        assertThat(registry.findAll("user-a")).extracting(Analysis::id).containsExactly("a1");
        assertThat(registry.findAll("user-b")).extracting(Analysis::id).containsExactly("b1");
        assertThat(registry.find("user-a", "b1")).isEmpty();
        assertThat(registry.remove("user-a", "b1")).isFalse();
    }

    @Test
    void createFindAndList() {
        registry.create(analysis("a1"));

        assertThat(registry.find(USER, "a1")).isPresent();
        assertThat(registry.findAll(USER)).hasSize(1);
        assertThat(published).isNotEmpty();
    }

    @Test
    void removeDeletesTheRowForGood() {
        registry.create(analysis("a1"));

        assertThat(registry.remove(USER, "a1")).isTrue();
        assertThat(registry.remove(USER, "a1")).isFalse();
        assertThat(published).anyMatch(e -> e instanceof AnalysisDeletedEvent);

        assertThat(newRegistry().findAll()).isEmpty();
    }

    @Test
    void restoresStateAcrossInstances() {
        Analysis original = analysis("a1");
        original.setEvaluation(evaluation());
        original.rename("My title");
        original.setApplied(LocalDate.of(2026, 10, 14));
        original.transition(AnalysisStage.AWAITING_REVIEW, 40);
        registry.create(original);

        Analysis restored = newRegistry().find(USER, "a1").orElseThrow();

        assertThat(restored.title()).isEqualTo("My title");
        assertThat(restored.appliedAt()).isEqualTo(LocalDate.of(2026, 10, 14));
        assertThat(restored.stage()).isEqualTo(AnalysisStage.AWAITING_REVIEW);
        assertThat(restored.score()).isEqualTo(58);
        assertThat(restored.shortDescription()).isEqualTo("Payment APIs in Java on a small team.");
        assertThat(restored.suggestions()).extracting("id").containsExactly("s1");
        assertThat(restored.postingText()).isEqualTo("Senior Java Developer");
    }

    @Test
    void userDescriptionSurvivesRestoreAndWinsOverEvaluation() {
        Analysis original = analysis("a1");
        original.setEvaluation(evaluation());
        original.setDescription("Mine.");
        registry.create(original);

        Analysis restored = newRegistry().find(USER, "a1").orElseThrow();
        assertThat(restored.shortDescription()).isEqualTo("Mine.");

        restored.setDescription(null); // clearing falls back to the evaluation value
        assertThat(restored.shortDescription()).isEqualTo("Payment APIs in Java on a small team.");
    }

    @Test
    void runningAnalysisIsRestoredFailedAndRetryable() {
        Analysis original = analysis("a1");
        original.transition(AnalysisStage.EVALUATING, 15);
        registry.create(original);

        Analysis restored = newRegistry().find(USER, "a1").orElseThrow();

        assertThat(restored.stage()).isEqualTo(AnalysisStage.FAILED);
        assertThat(restored.errorCode()).isEqualTo(JdbcAnalysisRegistry.INTERRUPTED);
        assertThat(restored.resetForRetry()).isTrue();
        assertThat(restored.stage()).isEqualTo(AnalysisStage.EVALUATING);
    }

    @Test
    void cancelledAnalysisIsRestoredAsIs() {
        Analysis original = analysis("a1");
        original.transition(AnalysisStage.REWRITING, 65);
        original.cancel();
        registry.create(original);

        Analysis restored = newRegistry().find(USER, "a1").orElseThrow();

        assertThat(restored.stage()).isEqualTo(AnalysisStage.CANCELLED);
        assertThat(restored.interruptedStage()).isEqualTo(AnalysisStage.REWRITING);
    }
}
