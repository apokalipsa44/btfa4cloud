package pl.example.cvchecker.gaps.repository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import pl.example.cvchecker.gaps.model.SkillCluster;

/**
 * PostgreSQL-backed grouped-skill store (docs/API.md §9), reusing the datasource that also persists
 * analyses and gaps. One row per cluster plus one row per member gap; the job replaces the whole set
 * on every run.
 */
@Component
@ConditionalOnProperty(name = "cvchecker.persistence", havingValue = "jdbc", matchIfMissing = true)
public class JdbcSkillClusterRepository implements SkillClusterRepository {

    private static final String CREATE_CLUSTERS = """
            CREATE TABLE IF NOT EXISTS skill_clusters (
                user_id    TEXT NOT NULL,
                id         TEXT PRIMARY KEY,
                label      TEXT NOT NULL,
                importance INTEGER NOT NULL,
                rationale  TEXT,
                created_at TEXT NOT NULL,
                updated_at TEXT NOT NULL
            )
            """;

    private static final String CREATE_MEMBERS = """
            CREATE TABLE IF NOT EXISTS skill_cluster_members (
                user_id    TEXT NOT NULL,
                cluster_id TEXT NOT NULL,
                gap_id     TEXT NOT NULL,
                PRIMARY KEY (user_id, cluster_id, gap_id)
            )
            """;

    private final JdbcTemplate jdbc;

    public JdbcSkillClusterRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        jdbc.execute(CREATE_CLUSTERS);
        jdbc.execute(CREATE_MEMBERS);
    }

    @Override
    public List<SkillCluster> findAll(String userId) {
        Map<String, List<String>> members = new LinkedHashMap<>();
        jdbc.query("SELECT cluster_id, gap_id FROM skill_cluster_members WHERE user_id = ?",
                rs -> { members.computeIfAbsent(rs.getString("cluster_id"), k -> new ArrayList<>())
                        .add(rs.getString("gap_id")); }, userId);
        return jdbc.query("SELECT * FROM skill_clusters WHERE user_id = ?", (rs, rowNum) -> new SkillCluster(
                rs.getString("user_id"),
                rs.getString("id"),
                rs.getString("label"),
                rs.getInt("importance"),
                rs.getString("rationale"),
                List.copyOf(members.getOrDefault(rs.getString("id"), List.of())),
                Instant.parse(rs.getString("created_at")),
                Instant.parse(rs.getString("updated_at"))), userId);
    }

    @Override
    @Transactional
    public void replaceAll(String userId, List<SkillCluster> clusters) {
        jdbc.update("DELETE FROM skill_cluster_members WHERE user_id = ?", userId);
        jdbc.update("DELETE FROM skill_clusters WHERE user_id = ?", userId);
        for (SkillCluster cluster : clusters) {
            jdbc.update("INSERT INTO skill_clusters (user_id, id, label, importance, rationale, created_at, updated_at)"
                            + " VALUES (?, ?, ?, ?, ?, ?, ?)",
                    userId, cluster.id(), cluster.label(), cluster.importance(), cluster.rationale(),
                    cluster.createdAt().toString(), cluster.updatedAt().toString());
            for (String gapId : cluster.memberGapIds()) {
                jdbc.update("INSERT INTO skill_cluster_members (user_id, cluster_id, gap_id) VALUES (?, ?, ?)",
                        userId, cluster.id(), gapId);
            }
        }
    }
}
