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
        // The project's own window anchors the chart; a single mistyped task year must not stretch
        // the axis to three years and squash every real bar into a couple of pixels
        List<LocalDate> anchor = new ArrayList<>();
        addDates(anchor, p.get("start_date"), p.get("end_date"), p.get("act_start"), p.get("act_end"));
        LocalDate lo = null;
        LocalDate hi = null;
        if (!anchor.isEmpty()) {
            lo = anchor.stream().min(LocalDate::compareTo).orElse(today).minusDays(WindowPad);
            hi = anchor.stream().max(LocalDate::compareTo).orElse(today).plusDays(WindowPad * 2);
        }
        List<LocalDate> dates = new ArrayList<>();
        int outside = 0;
        outside += keepInside(dates, lo, hi, p.get("start_date"), p.get("end_date"),
                p.get("act_start"), p.get("act_end"));
        for (Map<String, Object> t : taskRows) {
            outside += keepInside(dates, lo, hi, t.get("plan_start"), t.get("plan_end"),
                    t.get("act_start"), t.get("done_at"));
        }
        for (Map<String, Object> m : msRows) {
            outside += keepInside(dates, lo, hi, m.get("plan_date"), m.get("actual_date"));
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
        range.put("outside", outside);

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

    /** Days of slack outside the project window that still count for the timeline. */
    private static final int WindowPad = 45;

    /**
     * Adds the dates that fall inside the chart window and reports how many were left out,
     * so the page can say "N items are scheduled outside the project window".
     */
    private int keepInside(List<LocalDate> into, LocalDate lo, LocalDate hi, Object... raw) {
        int dropped = 0;
        for (Object o : raw) {
            LocalDate d = Values.date(o);
            if (d == null) {
                continue;
            }
            if (lo == null || (!d.isBefore(lo) && !d.isAfter(hi))) {
                into.add(d);
            } else {
                dropped++;
            }
        }
        return dropped;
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
        normalizeCode(v);
        checkCode(Values.str(v.get("code")), 0);
        requireNonNegative(v);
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
        boolean wantsRestore = body.containsKey("archived")
                && Values.i(body.get("archived"), 0) != 1
                && Values.i(old.get("archived"), 0) == 1;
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
        } else if (body.containsKey("archived")) {
            // A bare archive flag must still move the status with it, otherwise restoring a project
            // leaves it reading "Archived" while every list hides it again
            if (Values.i(body.get("archived"), 0) == 1) {
                String prev = Values.str(old.get("status"));
                data.put("archived", 1);
                data.put("status", "Archived");
                data.put("prev_status", "Archived".equals(prev) || prev.isEmpty()
                        ? Values.str(old.get("prev_status")) : prev);
            } else {
                data.put("archived", 0);
                data.put("status", Values.str(old.get("prev_status"), "In Progress"));
                data.put("prev_status", "");
            }
        }
        normalizeCode(data);
        if (data.containsKey("code")) {
            checkCode(Values.str(data.get("code")), id);
        }
        requireNonNegative(data);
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
        return Map.of("ok", true, "archived", Values.i(data.getOrDefault("archived", old.get("archived")), 0),
                "restored", wantsRestore);
    }

    @DeleteMapping("/{id}")
    public Map<String, Object> delete(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> p = require(id);
        // Removing a project also removes its tasks, milestones and BOM rows, so it stays an admin action
        if (!AuthInterceptor.user(req).isAdmin()) {
            throw new ApiException("error.admin_only", 403);
        }
        repo.deleteCascade(id);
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

    /** Codes are typed by hand, so surrounding blanks are dropped instead of being stored. */
    private void normalizeCode(Map<String, Object> m) {
        if (m.containsKey("code")) {
            m.put("code", Values.str(m.get("code")).trim());
        }
    }

    private void checkCode(String code, long excludeId) {
        if (repo.codeTaken(code, excludeId)) {
            throw new ApiException("error.code_exists", 400, code);
        }
    }

    /** Money fields are amounts, never deltas: a negative budget or rate corrupts every total. */
    private void requireNonNegative(Map<String, Object> m) {
        for (String f : ProjectRepo.NUMERIC) {
            if (m.containsKey(f) && Values.dbl(m.get(f), 0) < 0) {
                throw new ApiException("error.negative_number");
            }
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
