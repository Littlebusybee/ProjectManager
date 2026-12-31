package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.Maps;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.MilestoneRepo;
import com.bcb.pmb.repo.ProjectRepo;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.security.AuthInterceptor;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Milestones: reviews, prototyping, arrival, integration, delivery, acceptance, payment. */
@RestController
@RequestMapping("/api/milestones")
public class MilestoneController {

    private final MilestoneRepo repo;
    private final ProjectRepo projects;
    private final SystemRepo system;

    public MilestoneController(MilestoneRepo repo, ProjectRepo projects, SystemRepo system) {
        this.repo = repo;
        this.projects = projects;
        this.system = system;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(required = false) Long project_id,
                                    @RequestParam(name = "include_archived", defaultValue = "0") int includeArchived) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", repo.list(project_id, includeArchived == 1));
        if (project_id != null && project_id > 0) {
            out.put("summary", repo.summary(project_id));
        }
        return out;
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        long pid = Values.lng(body.get("project_id"));
        if (pid <= 0) {
            throw new ApiException("error.missing_project_id");
        }
        if (!projects.exists(pid)) {
            throw new ApiException("error.project_not_found", 404);
        }
        String name = Maps.require(body, "name", "field.milestone_name");
        Map<String, Object> v = defaults();
        v.putAll(Maps.pick(body, MilestoneRepo.FIELDS));
        v.put("name", name);
        requirePlanDate(v, Map.of());
        long id = repo.insert(pid, v);
        system.log(AuthInterceptor.user(req).username(), "New Milestone", "milestone", id, name);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body,
                                      HttpServletRequest req) {
        Map<String, Object> old = repo.get(id);
        if (old == null) {
            throw new ApiException("error.milestone_not_found", 404);
        }
        Map<String, Object> data = Maps.pick(body, MilestoneRepo.FIELDS);
        if (data.containsKey("name") && Values.str(data.get("name")).isEmpty()) {
            throw new ApiException("error.milestone_name_required");
        }
        requirePlanDate(data, old);
        // Marking a milestone achieved without an actual date fills in today
        String status = Values.str(data.getOrDefault("status", old.get("status")));
        if ("Achieved".equals(status) && !data.containsKey("actual_date")
                && Values.str(old.get("actual_date")).isEmpty()) {
            data.put("actual_date", Values.today());
        }
        repo.update(id, data);
        system.log(AuthInterceptor.user(req).username(), "Update Milestone", "milestone", id,
                String.join(",", data.keySet()));
        return Map.of("ok", true);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> m = repo.get(id);
        if (m == null) {
            throw new ApiException("error.milestone_not_found", 404);
        }
        repo.delete(id);
        system.log(AuthInterceptor.user(req).username(), "Delete Milestone", "milestone", id,
                Values.str(m.get("name")));
        return Map.of("ok", true);
    }

    /** A milestone is a point on the timeline, so its planned date is what puts it there. */
    private void requirePlanDate(Map<String, Object> data, Map<String, Object> old) {
        String date = data.containsKey("plan_date") ? Values.str(data.get("plan_date")) : Values.str(old.get("plan_date"));
        if (date.isEmpty()) {
            throw new ApiException("error.milestone_date_required", 400);
        }
        if (!data.containsKey("plan_date")) {
            data.put("plan_date", date);
        }
    }

    private Map<String, Object> defaults() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("kind", "Other");
        v.put("plan_date", "");
        v.put("actual_date", "");
        v.put("status", "Not Started");
        v.put("owner", "");
        v.put("notes", "");
        v.put("sort_order", 0);
        return v;
    }
}
