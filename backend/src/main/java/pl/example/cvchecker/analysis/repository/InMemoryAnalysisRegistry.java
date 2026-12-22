package pl.example.cvchecker.analysis.repository;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

import pl.example.cvchecker.analysis.model.Analysis;
import pl.example.cvchecker.analysis.model.AnalysisDeletedEvent;
import pl.example.cvchecker.analysis.model.AnalysisUpdatedEvent;

/**
 * Pure in-memory analysis registry (docs/API.md §8): a {@link ConcurrentHashMap} with no persistence
 * — a backend restart empties it. Selected only with {@code cvchecker.persistence=memory} (tests);
 * the default is the PostgreSQL-backed {@code JdbcAnalysisRegistry}. Every analysis change (and its
 * removal) is published as a Spring application event; the global SSE stream listens and fans out.
 */
@Component
@ConditionalOnProperty(name = "cvchecker.persistence", havingValue = "memory")
public class InMemoryAnalysisRegistry implements AnalysisRegistry {

    private final Map<String, Analysis> analyses = new ConcurrentHashMap<>();
    private final ApplicationEventPublisher events;

    public InMemoryAnalysisRegistry(ApplicationEventPublisher events) {
        this.events = events;
    }

    @Override
    public void create(Analysis analysis) {
        if (analyses.putIfAbsent(analysis.id(), analysis) != null) {
            throw new IllegalStateException("analysis already exists: " + analysis.id());
        }
        analysis.setChangeListener(() -> events.publishEvent(
                new AnalysisUpdatedEvent(analysis.userId(), analysis.summary())));
        events.publishEvent(new AnalysisUpdatedEvent(analysis.userId(), analysis.summary())); // the initial QUEUED state
    }

    @Override
    public Optional<Analysis> find(String userId, String id) {
        return Optional.ofNullable(analyses.get(id)).filter(a -> a.userId().equals(userId));
    }

    @Override
    public boolean remove(String userId, String id) {
        Analysis analysis = analyses.get(id);
        if (analysis == null || !analysis.userId().equals(userId)) {
            return false;
        }
        if (!analyses.remove(id, analysis)) {
            return false;
        }
        events.publishEvent(new AnalysisDeletedEvent(userId, id));
        return true;
    }

    @Override
    public Collection<Analysis> findAll(String userId) {
        return analyses.values().stream().filter(a -> a.userId().equals(userId)).toList();
    }

    @Override
    public Collection<Analysis> findAll() {
        return analyses.values();
    }
}
