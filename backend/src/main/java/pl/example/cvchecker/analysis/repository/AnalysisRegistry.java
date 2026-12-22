package pl.example.cvchecker.analysis.repository;

import java.util.Collection;
import java.util.Optional;

import pl.example.cvchecker.analysis.model.Analysis;

/**
 * Analysis storage (docs/API.md §8). Analyses are registered and queried only through this
 * interface. The default implementation is PostgreSQL-backed ({@code JdbcAnalysisRegistry}) so
 * analyses survive restarts; {@code cvchecker.persistence=memory} selects the volatile in-memory
 * variant used by tests.
 */
public interface AnalysisRegistry {

    /** Registers the analysis and starts broadcasting analysis.updated events for it. */
    void create(Analysis analysis);

    /** The analysis with this id, only when it belongs to {@code userId}. */
    Optional<Analysis> find(String userId, String id);

    /**
     * Removes the user's analysis and broadcasts an analysis.deleted event. False when the id is
     * unknown or belongs to another user.
     */
    boolean remove(String userId, String id);

    /** The user's analyses, newest first is the caller's concern. */
    Collection<Analysis> findAll(String userId);

    /** Every analysis across all users; used by the TTL cleanup, never by a request. */
    Collection<Analysis> findAll();
}
