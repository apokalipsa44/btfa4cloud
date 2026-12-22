package pl.example.cvchecker.api.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import pl.example.cvchecker.api.dto.UpdateClusterRequest;
import pl.example.cvchecker.gaps.model.SkillClustersResponse;
import pl.example.cvchecker.gaps.service.SkillClusterService;
import pl.example.cvchecker.security.CurrentUser;

/**
 * Grouped + ranked skills (docs/API.md §9): the canonical skills folded from all gap phrasings and
 * scored against the analysed postings. Read returns the current clusters; {@code /rebuild} runs the
 * regrouping synchronously and returns the refreshed payload. A cluster can be renamed (label only) or
 * removed — removing it also dismisses/deletes every gap it grouped.
 */
@RestController
@RequestMapping("/api/skill-gaps/clusters")
public class SkillClusterController {

    private final SkillClusterService clusters;
    private final CurrentUser currentUser;

    public SkillClusterController(SkillClusterService clusters, CurrentUser currentUser) {
        this.clusters = clusters;
        this.currentUser = currentUser;
    }

    @GetMapping
    public SkillClustersResponse list() {
        return clusters.snapshot(currentUser.id());
    }

    @PostMapping("/rebuild")
    public SkillClustersResponse rebuild() {
        return clusters.rebuildNow(currentUser.id());
    }

    @PatchMapping("/{id}")
    public SkillClustersResponse rename(@PathVariable String id,
            @RequestBody(required = false) UpdateClusterRequest body) {
        return clusters.rename(currentUser.id(), id, body == null ? null : body.label());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable String id) {
        clusters.delete(currentUser.id(), id);
        return ResponseEntity.noContent().build();
    }
}
