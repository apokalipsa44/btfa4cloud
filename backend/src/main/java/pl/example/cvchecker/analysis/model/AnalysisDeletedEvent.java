package pl.example.cvchecker.analysis.model;

/** Published when an analysis is removed (SSE event {@code analysis.deleted}, docs/API.md §7). */
public record AnalysisDeletedEvent(String userId, String analysisId) {
}
