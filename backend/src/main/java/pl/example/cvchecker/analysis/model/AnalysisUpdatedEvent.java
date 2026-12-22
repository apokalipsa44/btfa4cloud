package pl.example.cvchecker.analysis.model;
import pl.example.cvchecker.api.dto.AnalysisSummary;

/** Published on every stage/progress/title/score change; the global SSE stream pushes its payload. */
public record AnalysisUpdatedEvent(String userId, AnalysisSummary summary) {
}
