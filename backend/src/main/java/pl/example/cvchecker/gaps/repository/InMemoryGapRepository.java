package pl.example.cvchecker.gaps.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import pl.example.cvchecker.gaps.model.SkillGap;

/**
 * Volatile skill-gap store (docs/API.md §9): selected only with {@code cvchecker.persistence=memory}
 * (tests); the default is the PostgreSQL-backed {@code JdbcGapRepository}.
 */
@Component
@ConditionalOnProperty(name = "cvchecker.persistence", havingValue = "memory")
public class InMemoryGapRepository implements GapRepository {

    private final Map<String, SkillGap> gaps = new ConcurrentHashMap<>();

    @Override
    public List<SkillGap> findAll(String userId) {
        return gaps.values().stream().filter(g -> g.userId().equals(userId)).toList();
    }

    @Override
    public Optional<SkillGap> find(String userId, String id) {
        return Optional.ofNullable(gaps.get(id)).filter(g -> g.userId().equals(userId));
    }

    @Override
    public void save(SkillGap gap) {
        gaps.put(gap.id(), gap);
    }

    @Override
    public boolean delete(String userId, String id) {
        SkillGap gap = gaps.get(id);
        if (gap == null || !gap.userId().equals(userId)) {
            return false;
        }
        return gaps.remove(id, gap);
    }
}
