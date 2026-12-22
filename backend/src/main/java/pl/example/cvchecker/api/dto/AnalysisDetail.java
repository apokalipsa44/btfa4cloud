package pl.example.cvchecker.api.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import pl.example.cvchecker.analysis.model.Analysis;
import pl.example.cvchecker.analysis.model.AnalysisStage;
import pl.example.cvchecker.analysis.model.AnalysisSuggestion;
import pl.example.cvchecker.analysis.model.PostingSource;
import pl.example.cvchecker.llm.model.CvChange;
import pl.example.cvchecker.llm.model.Requirement;

/**
 * Analysis detail (docs/API.md §4): the summary plus the posting provenance and, once stage 1
 * finished, the evaluation payload. {@code sourceUrl}/{@code postingText}/{@code postingSource}/
 * {@code postingTruncated} describe the posting actually used; {@code requirements}/{@code summary}/
 * {@code shortDescription}/{@code matchedKeywords}/{@code missingKeywords}/{@code suggestions} are
 * present after evaluation, {@code appliedChanges} after the rewrite, {@code resultUrl} only when
 * COMPLETED.
 */
public record AnalysisDetail(String id, String title, AnalysisStage stage, Integer score, String shortDescription,
        Integer progress, long attemptId, AnalysisStage interruptedStage, String stageMessage, LocalDate appliedAt,
        Instant createdAt, Instant updatedAt, String modelId, String errorCode, String errorMessage,
        String sourceUrl, String postingText, PostingSource postingSource, boolean postingTruncated,
        List<Requirement> requirements, String summary, List<String> matchedKeywords, List<String> missingKeywords,
        List<AnalysisSuggestion> suggestions, List<CvChange> appliedChanges, String resultUrl) {
}
