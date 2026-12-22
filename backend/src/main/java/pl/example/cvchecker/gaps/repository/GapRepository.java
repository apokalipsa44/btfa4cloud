package pl.example.cvchecker.gaps.repository;

import java.util.List;
import java.util.Optional;

import pl.example.cvchecker.gaps.model.SkillGap;

/**
 * Skill-gap storage (docs/API.md §9). The default implementation is PostgreSQL-backed
 * ({@code JdbcGapRepository}) so curated gaps survive restarts; {@code cvchecker.persistence=memory}
 * selects the volatile in-memory variant used by tests (mirrors the analysis registry seam).
 */
public interface GapRepository {

    List<SkillGap> findAll(String userId);

    Optional<SkillGap> find(String userId, String id);

    /** Inserts a new gap or replaces the existing row with the same id. */
    void save(SkillGap gap);

    /** Hard-deletes the user's gap. False when the id is unknown or belongs to another user. */
    boolean delete(String userId, String id);
}
