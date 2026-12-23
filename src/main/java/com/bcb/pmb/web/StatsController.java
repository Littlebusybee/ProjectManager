package com.bcb.pmb.web;

import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.ProjectRepo;
import com.bcb.pmb.repo.SystemRepo;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Statistics: global overview and cost breakdowns. */
@RestController
@RequestMapping("/api/stats")
public class StatsController {

    private final JdbcTemplate jdbc;
    private final ProjectRepo projects;
    private final SystemRepo system;

    public StatsController(JdbcTemplate jdbc, ProjectRepo projects, SystemRepo system) {
        this.jdbc = jdbc;
        this.projects = projects;
        this.system = system;
    }

    @GetMapping("/overview")
    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("project_total", count("SELECT COUNT(*) FROM projects WHERE archived = 0"));
        out.put("project_active", count("SELECT COUNT(*) FROM projects WHERE archived = 0 AND status IN ('In Progress','Initiated')"));
        out.put("project_done", count("SELECT COUNT(*) FROM projects WHERE archived = 0 AND status = 'Done'"));
        out.put("task_total", count("SELECT COUNT(*) FROM tasks t "
                + "JOIN projects p ON p.id = t.project_id AND p.archived = 0"));
        out.put("task_open", count("SELECT COUNT(*) FROM tasks t "
                + "JOIN projects p ON p.id = t.project_id AND p.archived = 0 WHERE t.status <> 'Done'"));
        out.put("task_doing", count("SELECT COUNT(*) FROM tasks t "
                + "JOIN projects p ON p.id = t.project_id AND p.archived = 0 WHERE t.status = 'In Progress'"));
        out.put("task_overdue", count("SELECT COUNT(*) FROM tasks t "
                + "JOIN projects p ON p.id = t.project_id AND p.archived = 0 WHERE t.status <> 'Done' "
                + "AND COALESCE(t.plan_end,'') <> '' AND t.plan_end < '" + Values.today() + "'"));
        out.put("material_total", sum("SELECT COALESCE(SUM(b.qty * b.unit_price), 0) FROM bom_items b "
                + "JOIN projects p ON p.id = b.project_id AND p.archived = 0"));
        out.put("labor_total", sum("SELECT COALESCE(SUM(t.act_hours * p.labor_rate), 0) "
                + "FROM tasks t JOIN projects p ON p.id = t.project_id AND p.archived = 0"));
        out.put("bom_count", count("SELECT COUNT(*) FROM bom_items b "
                + "JOIN projects p ON p.id = b.project_id AND p.archived = 0"));
        out.put("ms_total", count("SELECT COUNT(*) FROM milestones m "
                + "JOIN projects p ON p.id = m.project_id AND p.archived = 0"));
        out.put("ms_done", count("SELECT COUNT(*) FROM milestones m "
                + "JOIN projects p ON p.id = m.project_id AND p.archived = 0 WHERE m.status = 'Achieved'"));
        out.put("ms_late", count("SELECT COUNT(*) FROM milestones m "
                + "JOIN projects p ON p.id = m.project_id AND p.archived = 0 "
                + "WHERE m.status <> 'Achieved' AND m.status <> 'Cancelled' "
                + "AND COALESCE(m.plan_date,'') <> '' AND m.plan_date < '" + Values.today() + "'"));
        out.put("budget_total", sum("SELECT COALESCE(SUM(budget), 0) FROM projects WHERE archived = 0"));
        out.put("quote_total", sum("SELECT COALESCE(SUM(quote_price), 0) FROM projects WHERE archived = 0"));

        List<Map<String, Object>> all = projects.list("0", "", "");
        all.sort(Comparator.comparingDouble((Map<String, Object> m) -> Values.dbl(m.get("total_cost"))).reversed());
        out.put("top_projects", all.size() > 6 ? new ArrayList<>(all.subList(0, 6)) : all);

        out.put("by_category", jdbc.queryForList(
                "SELECT COALESCE(NULLIF(b.category,''),'Uncategorized') AS category, COUNT(*) AS cnt, "
                        + "SUM(b.qty * b.unit_price) AS amount FROM bom_items b "
                        + "JOIN projects p ON p.id = b.project_id AND p.archived = 0 "
                        + "GROUP BY COALESCE(NULLIF(b.category,''),'Uncategorized') ORDER BY amount DESC"));
        out.put("task_by_status", jdbc.queryForList(
                "SELECT t.status AS status, COUNT(*) AS cnt FROM tasks t "
                        + "JOIN projects p ON p.id = t.project_id AND p.archived = 0 GROUP BY t.status"));
        out.put("recent", system.activities(15));
        return out;
    }

    /** Cost breakdown of live projects only: archiving a project retires it from every statistic. */
    @GetMapping("/cost")
    public Map<String, Object> cost(@RequestParam(defaultValue = "category") String group) {
        String live = " FROM bom_items b JOIN projects p ON p.id = b.project_id AND p.archived = 0 ";
        String sql;
        switch (group) {
            case "supplier":
                sql = "SELECT COALESCE(NULLIF(b.supplier,''),'Unspecified') AS name, "
                        + "SUM(b.qty * b.unit_price) AS amount, COUNT(*) AS cnt" + live
                        + "GROUP BY COALESCE(NULLIF(b.supplier,''),'Unspecified') ORDER BY amount DESC";
                break;
            case "project":
                sql = "SELECT p.name AS name, SUM(b.qty * b.unit_price) AS amount, COUNT(*) AS cnt" + live
                        + "GROUP BY b.project_id, p.name ORDER BY amount DESC";
                break;
            case "status":
                sql = "SELECT b.purchase_status AS name, SUM(b.qty * b.unit_price) AS amount, COUNT(*) AS cnt" + live
                        + "GROUP BY b.purchase_status ORDER BY amount DESC";
                break;
            default:
                group = "category";
                sql = "SELECT COALESCE(NULLIF(b.category,''),'Uncategorized') AS name, "
                        + "SUM(b.qty * b.unit_price) AS amount, COUNT(*) AS cnt" + live
                        + "GROUP BY COALESCE(NULLIF(b.category,''),'Uncategorized') ORDER BY amount DESC";
                break;
        }
        List<Map<String, Object>> items = jdbc.queryForList(sql);
        double total = 0;
        for (Map<String, Object> it : items) {
            it.put("amount", Values.round2(Values.dbl(it.get("amount"))));
            total += Values.dbl(it.get("amount"));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("group", group);
        out.put("items", items);
        out.put("total", Values.round2(total));
        return out;
    }

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    private double sum(String sql) {
        Double v = jdbc.queryForObject(sql, Double.class);
        return v == null ? 0 : Values.round2(v);
    }
}
