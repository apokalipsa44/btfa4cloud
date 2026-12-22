package pl.example.cvchecker.api.dto;
import pl.example.cvchecker.gaps.model.GapKind;

/** Body of {@code POST /api/skill-gaps} (docs/API.md §9): the text is required, kind/note optional. */
public record CreateGapRequest(String text, GapKind kind, String note) {
}
