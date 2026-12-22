package pl.example.cvchecker.gaps.repository;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import pl.example.cvchecker.gaps.model.SkillCluster;

/**
 * Volatile grouped-skill store (docs/API.md §9): selected only with
 * {@code cvchecker.persistence=memory} (tests); the default is the PostgreSQL-backed
 * {@code JdbcSkillClusterRepository}.
 */
@Component
@ConditionalOnProperty(name = "cvchecker.persistence", havingValue = "memory")
public class InMemorySkillClusterRepository implements SkillClusterRepository {

    private final Map<String, List<SkillCluster>> byUser = new ConcurrentHashMap<>();

    @Override
    public List<SkillCluster> findAll(String userId) {
        return byUser.getOrDefault(userId, List.of());
    }

    @Override
    public void replaceAll(String userId, List<SkillCluster> clusters) {
        byUser.put(userId, List.copyOf(clusters));
    }
}
