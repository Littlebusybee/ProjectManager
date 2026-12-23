package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.Maps;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.MilestoneRepo;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Projects: list (with cost roll-up), detail, CRUD, archive, plan view. */
@RestController
@RequestMapping("/api/projects")
public class ProjectController {

    private final ProjectRepo repo;
    private final TaskRepo tasks;
    private final MilestoneRepo milestones;
    private final SystemRepo system;

    public ProjectController(ProjectRepo repo, TaskRepo tasks, MilestoneRepo milestones, SystemRepo system) {
        this.repo = repo;
        this.tasks = tasks;
        this.milestones = milestones;
        this.system = system;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam(defaultValue = "0") String archived,
                                    @RequestParam(defaultValue = "") String status,
                                    @RequestParam(defaultValue = "") String q) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", repo.list(archived, status, q));
        return out;
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable long id) {
        Map<String, Object> p = require(id);
        p.put("stats", repo.stats(id));
        return p;
    }

    @GetMapping("/{id}/summary")
    public Map<String, Object> summary(@PathVariable long id) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> p = require(id);
        out.put("project", p);
        out.put("stats", repo.stats(id));
        return out;
    }

    /** Plan view data: task bars, milestones, timeline range (ready for the Gantt chart). */
    @GetMapping("/{id}/plan")
    public Map<String, Object> plan(@PathVariable long id) {
        Map<String, Object> p = require(id);
        List<Map<String, Object>> taskRows = tasks.list(id, "", "");
        List<Map<String, Object>> msRows = milestones.list(id);

        LocalDate today = Values.today0();
        List<LocalDate> dates = new ArrayList<>();
        addDates(dates, p.get("start_date"), p.get("end_date"), p.get("act_start"), p.get("act_end"));
        for (Map<String, Object> t : taskRows) {
            addDates(dates, t.get("plan_start"), t.get("plan_end"), t.get("act_start"), t.get("done_at"));
        }
        for (Map<String, Object> m : msRows) {
            addDates(dates, m.get("plan_date"), m.get("actual_date"));
        }
        dates.add(today);
        LocalDate min = dates.stream().min(LocalDate::compareTo).orElse(today.minusDays(7));
        LocalDate max = dates.stream().max(LocalDate::compareTo).orElse(today.plusDays(28));
        // Keep 3 days of margin on both sides so bars never touch the edge
        LocalDate from = min.minusDays(3);
        LocalDate to = max.plusDays(3);

        Map<String, Object> range = new LinkedHashMap<>();
        range.put("from", from.toString());
        range.put("to", to.toString());
        range.put("days", Values.daysBetween(from, to) + 1);
        range.put("today", today.toString());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("project", p);
        out.put("tasks", taskRows);
        out.put("milestones", msRows);
        out.put("milestone_summary", milestones.summary(id));
        out.put("range", range);
        return out;
    }

    private void addDates(List<LocalDate> into, Object... raw) {
        for (Object o : raw) {
            LocalDate d = Values.date(o);
            if (d != null) {
                into.add(d);
            }
        }
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        String name = Maps.require(body, "name", "Project Name");
        Map<String, Object> v = defaults();
        v.putAll(Maps.numbers(Maps.pick(body, ProjectRepo.FIELDS), ProjectRepo.NUMERIC));
        v.put("name", name);
        // The archive flag is owned by the status logic and the archive endpoint only
        v.remove("prev_status");
        v.put("archived", 0);
        checkDates(v);
        long id = repo.insert(v);
        system.log(AuthInterceptor.user(req).username(), "New Project", "project", id, name);
        return Map.of("id", id);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@PathVariable long id, @RequestBody Map<String, Object> body,
                                      HttpServletRequest req) {
        Map<String, Object> old = require(id);
        Map<String, Object> data = Maps.numbers(Maps.pick(body, ProjectRepo.FIELDS), ProjectRepo.NUMERIC);
        if (data.containsKey("name") && Values.str(data.get("name")).isEmpty()) {
            throw new ApiException("error.project_name_required");
        }
        // Status and the archive flag cannot drift apart, whichever entry point sets them
        data.remove("archived");
        data.remove("prev_status");
        if (data.containsKey("status")) {
            String status = Values.str(data.get("status"));
            if ("Archived".equals(status)) {
                data.put("archived", 1);
                String prev = Values.str(old.get("status"));
                data.put("prev_status", "Archived".equals(prev) || prev.isEmpty()
                        ? Values.str(old.get("prev_status")) : prev);
            } else {
                data.put("archived", 0);
                data.put("prev_status", "");
            }
        }
        // A partial patch still has to honour the dates that are already stored
        Map<String, Object> merged = new LinkedHashMap<>(old);
        merged.putAll(data);
        checkDates(merged);
        if (!data.isEmpty()) {
            data.remove("id");
        }
        repo.update(id, data);
        system.log(AuthInterceptor.user(req).username(), "Update Project", "project", id,
                String.join(",", data.keySet()));
        return Map.of("ok", true);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> p = require(id);
        repo.delete(id);
        system.log(AuthInterceptor.user(req).username(), "Delete Project", "project", id, Values.str(p.get("name")));
        return Map.of("ok", true);
    }

    @PostMapping("/{id}/archive")
    public Map<String, Object> archive(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> p = require(id);
        boolean archiving = Values.i(p.get("archived"), 0) != 1;
        String status = Values.str(p.get("status"));
        // Archiving hides the project from the default list and moves it to the Archived status,
        // keeping the status it had so that restoring gives it back.
        if (archiving) {
            String prev = "Archived".equals(status) || status.isEmpty()
                    ? Values.str(p.get("prev_status")) : status;
            repo.setArchived(id, 1, "Archived", prev);
        } else {
            String prev = Values.str(p.get("prev_status"));
            repo.setArchived(id, 0, prev.isEmpty() ? "In Progress" : prev, "");
        }
        system.log(AuthInterceptor.user(req).username(), archiving ? "Archive Project" : "Unarchive",
                "project", id, Values.str(p.get("name")));
        return Map.of("archived", archiving ? 1 : 0);
    }

    /** Plan and actual windows must run forward, same rule as tasks (dates are plain day values). */
    private void checkDates(Map<String, Object> m) {
        LocalDate ps = Values.date(m.get("start_date"));
        LocalDate pe = Values.date(m.get("end_date"));
        if (ps != null && pe != null && ps.isAfter(pe)) {
            throw new ApiException("error.plan_range", 400, pe, ps);
        }
        LocalDate as = Values.date(m.get("act_start"));
        LocalDate ae = Values.date(m.get("act_end"));
        if (as != null && ae != null && as.isAfter(ae)) {
            throw new ApiException("error.actual_range", 400, ae, as);
        }
    }

    private Map<String, Object> require(long id) {
        Map<String, Object> p = repo.get(id);
        if (p == null) {
            throw new ApiException("error.project_not_found", 404);
        }
        return p;
    }

    private Map<String, Object> defaults() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("code", "");
        v.put("customer", "");
        v.put("owner", "");
        v.put("status", "In Progress");
        v.put("priority", "Medium");
        v.put("start_date", Values.today());
        v.put("end_date", "");
        v.put("act_start", "");
        v.put("act_end", "");
        v.put("budget", 0.0);
        v.put("labor_rate", 0.0);
        v.put("quote_price", 0.0);
        v.put("description", "");
        v.put("archived", 0);
        return v;
    }
}
