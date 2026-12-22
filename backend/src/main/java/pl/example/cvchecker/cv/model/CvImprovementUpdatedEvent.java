package pl.example.cvchecker.cv.model;
import pl.example.cvchecker.api.dto.CvImprovementState;

/** Published on every CV-build stage change; the global SSE stream pushes its payload (docs/API.md §10). */
public record CvImprovementUpdatedEvent(String userId, CvImprovementState state) {
}
