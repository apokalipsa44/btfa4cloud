package pl.example.cvchecker.gaps.repository;

import java.util.List;

import pl.example.cvchecker.gaps.model.SkillCluster;

/**
 * Grouped-skill storage (docs/API.md §9). The default implementation is PostgreSQL-backed
 * ({@code JdbcSkillClusterRepository}) so clusters survive restarts;
 * {@code cvchecker.persistence=memory} selects the volatile in-memory variant (mirrors the gap seam).
 */
public interface SkillClusterRepository {

    List<SkillCluster> findAll(String userId);

    /** Replaces the user's whole cluster set; the regrouping job recomputes it from scratch. */
    void replaceAll(String userId, List<SkillCluster> clusters);
}
