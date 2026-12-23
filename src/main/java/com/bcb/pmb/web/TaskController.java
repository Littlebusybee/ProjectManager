package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.Maps;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.ProjectRepo;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.repo.TaskRepo;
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

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tasks: list-style management (grouped by phase, no kanban columns). */
@RestController
@RequestMapping("/api/tasks")
public class TaskController {

    private final TaskRepo repo;
    private final ProjectRepo projects;
    private final SystemRepo system;

    public TaskController(TaskRepo repo, ProjectRepo projects, SystemRepo system) {
        this.repo = repo;
        this.projects = projects;
        this.system = system;
    }

    @GetMapping
    public List<Map<String, Object>> list(@RequestParam(required = false) Long project_id,
                                          @RequestParam(defaultValue = "") String status,
                                          @RequestParam(defaultValue = "") String q,
                                          @RequestParam(name = "include_archived", defaultValue = "0") int includeArchived) {
        if (project_id != null && project_id > 0 && includeArchived != 1) {
            // A project's own task tab keeps working after the project is archived
            includeArchived = 1;
        }
        return repo.list(project_id, status, q, includeArchived == 1);
    }

    /** Manual ranking inside a project: { "dir": "up" | "down", "same_phase": true|false }. */
    @PostMapping("/{id}/move")
    public Map<String, Object> move(@PathVariable long id, @RequestBody(required = false) Map<String, Object> body,
                                    HttpServletRequest req) {
        Map<String, Object> t = repo.get(id);
        if (t == null) {
            throw new ApiException("error.task_not_found", 404);
        }
        Map<String, Object> b = body == null ? Map.of() : body;
        String dir = "up".equalsIgnoreCase(Values.str(b.get("dir"))) ? "up" : "down";
        boolean samePhase = Values.i(b.get("same_phase"), 0) == 1
                || Boolean.TRUE.equals(b.get("same_phase"))
                || "true".equalsIgnoreCase(Values.str(b.get("same_phase")));
        boolean moved = repo.move(id, dir, samePhase);
        if (moved) {
            system.log(AuthInterceptor.user(req).username(), "Reorder Task", "task", id, dir);
        }
        return Map.of("ok", true, "moved", moved);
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
        String name = Maps.require(body, "name", "field.task_name");
        Map<String, Object> v = defaults();
        v.putAll(Maps.numbers(Maps.pick(body, TaskRepo.FIELDS), TaskRepo.NUMERIC));
        v.put("name", name);
        // Actual finish may be entered manually for historical tasks: done_at is not in FIELDS, so pick() would drop it
        if (body.containsKey("done_at")) {
            v.put("done_at", Values.str(body.get("done_at")));
        }
        v.put("progress", Values.i(v.get("progress"), 0));
        if ("Done".equals(Values.str(v.get("status")))) {
            v.put("progress", 100);
        }
        checkDates(v);
        long id = repo.insert(pid, v);
        system.log(AuthInterceptor.user(req).username(), "New Task", "task", id, name);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body,
                                      HttpServletRequest req) {
        Map<String, Object> old = repo.get(id);
        if (old == null) {
            throw new ApiException("error.task_not_found", 404);
        }
        Map<String, Object> data = Maps.numbers(Maps.pick(body, TaskRepo.FIELDS), TaskRepo.NUMERIC);
        if (body.containsKey("done_at")) {
            data.put("done_at", Values.str(body.get("done_at")));
        }
        if (data.containsKey("name") && Values.str(data.get("name")).isEmpty()) {
            throw new ApiException("error.task_name_required");
        }
        if (data.containsKey("progress")) {
            data.put("progress", Math.max(0, Math.min(100, Values.i(data.get("progress"), 0))));
        }
        if ("Done".equals(Values.str(data.get("status")))) {
            data.put("progress", 100);
        }
        // Single-field edits are validated against stored values too, so an edit cannot create a conflict
        Map<String, Object> merged = new LinkedHashMap<>(old);
        merged.putAll(data);
        if (data.containsKey("status") && !"Done".equals(Values.str(data.get("status")))
                && !data.containsKey("done_at")) {
            merged.put("done_at", "");
        }
        checkDates(merged);
        repo.update(id, data);
        system.log(AuthInterceptor.user(req).username(), "Update Task", "task", id,
                String.join(",", data.keySet()));
        return Map.of("ok", true);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> t = repo.get(id);
        if (t == null) {
            throw new ApiException("error.task_not_found", 404);
        }
        repo.delete(id);
        system.log(AuthInterceptor.user(req).username(), "Delete Task", "task", id, Values.str(t.get("name")));
        return Map.of("ok", true);
    }

    @PostMapping("/bulk")
    public Map<String, Object> bulk(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        List<Long> ids = Maps.longs(body.get("ids"));
        Map<String, Object> patch = Maps.pick(body, List.of("status", "assignee", "phase", "priority"));
        if (ids.isEmpty() || patch.isEmpty()) {
            throw new ApiException("error.missing_ids_or_fields");
        }
        int n = repo.bulk(ids, patch);
        system.log(AuthInterceptor.user(req).username(), "Bulk Update Tasks", "task", null, n + " rows");
        return Map.of("updated", n);
    }

    /** Hard date validation: contradictory data is rejected; single-field edits are merged with stored values first. */
    private void checkDates(Map<String, Object> m) {
        LocalDate ps = Values.date(m.get("plan_start"));
        LocalDate pe = Values.date(m.get("plan_end"));
        if (ps != null && pe != null && ps.isAfter(pe)) {
            throw new ApiException("error.plan_range", 400, pe, ps);
        }
        // Planned hours obey the same physical rule: a plan squeezed into one day holds at most 24 h
        if (ps != null && pe != null) {
            long days = ChronoUnit.DAYS.between(ps, pe) + 1;
            double cap = days * 24.0;
            double hours = Values.dbl(m.get("est_hours"), 0);
            if (hours > cap) {
                throw new ApiException("error.est_hours", 400,
                        Values.round2(hours), days, Values.round2(cap));
            }
        }
        LocalDate actStart = Values.date(m.get("act_start"));
        LocalDate done = Values.date(m.get("done_at"));
        if (actStart != null && done != null && actStart.isAfter(done)) {
            throw new ApiException("error.actual_range", 400, done, actStart);
        }
        // Actual hours are person-hours inside the elapsed window: one day cannot hold more than 24 h
        if (actStart != null && done != null) {
            long days = ChronoUnit.DAYS.between(actStart, done) + 1;
            double cap = days * 24.0;
            double hours = Values.dbl(m.get("act_hours"), 0);
            if (hours > cap) {
                throw new ApiException("error.actual_hours", 400,
                        Values.round2(hours), days, Values.round2(cap));
            }
        }
    }

    private Map<String, Object> defaults() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("phase", "Ungrouped");
        v.put("assignee", "");
        v.put("status", "To Do");
        v.put("priority", "Medium");
        v.put("plan_start", "");
        v.put("plan_end", "");
        v.put("act_start", "");
        v.put("est_hours", 0.0);
        v.put("act_hours", 0.0);
        v.put("progress", 0);
        v.put("notes", "");
        v.put("sort_order", 0);
        return v;
    }
}
