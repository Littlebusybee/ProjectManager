package com.bcb.pmb.repo;

import com.bcb.pmb.common.DbUtil;
import com.bcb.pmb.common.Values;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Project repository: list aggregation (BOM, tasks, overdue, hours), detail, cost stats. */
@Repository
public class ProjectRepo {

    public static final List<String> FIELDS = List.of("code", "name", "customer", "owner", "status",
            "priority", "start_date", "end_date", "act_start", "act_end", "budget", "labor_rate", "quote_price",
            "description", "archived", "prev_status");
    public static final List<String> NUMERIC = List.of("budget", "labor_rate", "quote_price");

    private static final String LIST_SQL =
            "SELECT p.*, "
            + " COALESCE(b.material_cost, 0) AS material_cost, COALESCE(b.bom_count, 0) AS bom_count,"
            + " COALESCE(t.task_count, 0) AS task_count, COALESCE(t.done_count, 0) AS task_done,"
            + " COALESCE(t.overdue, 0) AS overdue, COALESCE(t.act_hours, 0) AS act_hours,"
            + " COALESCE(t.est_hours, 0) AS est_hours, COALESCE(t.progress_sum, 0) AS progress_sum,"
            + " COALESCE(t.progress_weighted, 0) AS progress_weighted,"
            + " COALESCE(m.ms_total, 0) AS ms_total, COALESCE(m.ms_done, 0) AS ms_done,"
            + " COALESCE(m.ms_late, 0) AS ms_late "
            + "FROM projects p "
            + "LEFT JOIN (SELECT project_id, SUM(qty * unit_price) AS material_cost, COUNT(*) AS bom_count "
            + "           FROM bom_items GROUP BY project_id) b ON b.project_id = p.id "
            + "LEFT JOIN (SELECT project_id, COUNT(*) AS task_count, "
            + "                  SUM(CASE WHEN status = 'Done' THEN 1 ELSE 0 END) AS done_count, "
            + "                  SUM(CASE WHEN status <> 'Done' AND COALESCE(plan_end, '') <> '' "
            + "                            AND plan_end < ? THEN 1 ELSE 0 END) AS overdue, "
            + "                  SUM(act_hours) AS act_hours, SUM(est_hours) AS est_hours, "
            + "                  SUM(progress) AS progress_sum, "
            + "                  SUM(COALESCE(est_hours, 0) * COALESCE(progress, 0)) AS progress_weighted "
            + "           FROM tasks GROUP BY project_id) t ON t.project_id = p.id "
            + "LEFT JOIN (SELECT project_id, COUNT(*) AS ms_total, "
            + "                  SUM(CASE WHEN status = 'Achieved' THEN 1 ELSE 0 END) AS ms_done, "
            + "                  SUM(CASE WHEN status <> 'Achieved' AND status <> 'Cancelled' "
            + "                            AND COALESCE(plan_date, '') <> '' AND plan_date < ? "
            + "                      THEN 1 ELSE 0 END) AS ms_late "
            + "           FROM milestones GROUP BY project_id) m ON m.project_id = p.id ";

    private final JdbcTemplate jdbc;

    public ProjectRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> list(String archived, String status, String q) {
        List<Object> args = new ArrayList<>();
        args.add(Values.today());
        args.add(Values.today());
        StringBuilder where = new StringBuilder(" WHERE 1 = 1 ");
        if (!"all".equals(archived)) {
            where.append(" AND p.archived = ? ");
            args.add(Values.i(archived, 0));
        }
        if (status != null && !status.isEmpty()) {
            where.append(" AND p.status = ? ");
            args.add(status);
        }
        if (q != null && !q.trim().isEmpty()) {
            String like = Values.like(q);
            where.append(" AND (LOWER(COALESCE(p.name,'')) LIKE LOWER(?) OR LOWER(COALESCE(p.code,'')) LIKE LOWER(?)")
                    .append(" OR LOWER(COALESCE(p.customer,'')) LIKE LOWER(?) OR LOWER(COALESCE(p.owner,'')) LIKE LOWER(?)")
                    .append(" OR LOWER(COALESCE(p.description,'')) LIKE LOWER(?)) ");
            for (int i = 0; i < 5; i++) {
                args.add(like);
            }
        }
        String sql = LIST_SQL + where + " ORDER BY p.archived, p.id DESC";
        List<Map<String, Object>> rows = jdbc.queryForList(sql, args.toArray());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add(enrich(r));
        }
        return out;
    }

    public Map<String, Object> get(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList(LIST_SQL + " WHERE p.id = ?",
                Values.today(), Values.today(), id);
        return rows.isEmpty() ? null : enrich(rows.get(0));
    }

    public boolean exists(long id) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM projects WHERE id = ?", Integer.class, id);
        return n != null && n > 0;
    }

    /** Codes identify a project on every list and chart, so two live projects may not share one. */
    public boolean codeTaken(String code, long excludeId) {
        if (code == null || code.trim().isEmpty()) {
            return false;
        }
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM projects WHERE LOWER(TRIM(code)) = LOWER(?) AND id <> ?",
                Integer.class, code.trim(), excludeId);
        return n != null && n > 0;
    }

    public long insert(Map<String, Object> values) {
        StringBuilder cols = new StringBuilder();
        StringBuilder marks = new StringBuilder();
        List<Object> args = new ArrayList<>();
        for (String f : FIELDS) {
            if (values.containsKey(f)) {
                cols.append(cols.length() == 0 ? "" : ",").append(f);
                marks.append(marks.length() == 0 ? "?" : ",?");
                args.add(values.get(f));
            }
        }
        cols.append(",created_at,updated_at");
        marks.append(",?,?");
        args.add(Values.now());
        args.add(Values.now());
        String sql = "INSERT INTO projects(" + cols + ") VALUES(" + marks + ")";
        return DbUtil.insertAndId(jdbc, sql, args.toArray());
    }

    public void update(long id, Map<String, Object> data) {
        if (data.isEmpty()) {
            return;
        }
        StringBuilder sets = new StringBuilder();
        List<Object> args = new ArrayList<>();
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (!FIELDS.contains(e.getKey())) {
                continue;
            }
            sets.append(sets.length() == 0 ? "" : ",").append(e.getKey()).append(" = ?");
            args.add(e.getValue());
        }
        if (sets.length() == 0) {
            return;
        }
        sets.append(",updated_at = ?");
        args.add(Values.now());
        args.add(id);
        jdbc.update("UPDATE projects SET " + sets + " WHERE id = ?", args.toArray());
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM projects WHERE id = ?", id);
    }

    /**
     * Removing a project removes everything that belongs to it. The child rows are deleted first, so the
     * result is the same whether or not the database enforces the foreign keys.
     */
    public void deleteCascade(long id) {
        jdbc.update("DELETE FROM bom_items WHERE project_id = ?", id);
        jdbc.update("DELETE FROM tasks WHERE project_id = ?", id);
        jdbc.update("DELETE FROM milestones WHERE project_id = ?", id);
        jdbc.update("DELETE FROM projects WHERE id = ?", id);
    }

    /** Archive flag and status travel together: archived rows read {@code Archived}, the previous status is kept. */
    public void setArchived(long id, int archived, String status, String prevStatus) {
        jdbc.update("UPDATE projects SET archived = ?, status = ?, prev_status = ?, updated_at = ? WHERE id = ?",
                archived, status, prevStatus, Values.now(), id);
    }

    /** Derived cost and progress fields; total cost = material cost + actual hours × labor rate. */
    public Map<String, Object> enrich(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>(r);
        double material = Values.dbl(m.get("material_cost"));
        double laborRate = Values.dbl(m.get("labor_rate"));
        double actHours = Values.dbl(m.get("act_hours"));
        double labor = laborRate * actHours;
        double total = material + labor;
        double budget = Values.dbl(m.get("budget"));
        double quote = Values.dbl(m.get("quote_price"));
        int taskCount = Values.i(m.get("task_count"), 0);
        int done = Values.i(m.get("task_done"), 0);
        m.put("material_cost", Values.round2(material));
        m.put("act_hours", Values.round2(actHours));
        m.put("labor_cost", Values.round2(labor));
        m.put("total_cost", Values.round2(total));
        m.put("budget", Values.round2(budget));
        m.put("quote_price", Values.round2(quote));
        m.put("margin", Values.round2(quote - total));
        m.put("budget_usage", budget > 0 ? Math.round(total / budget * 1000.0) / 10.0 : 0);

        // Actual progress: weight by estimated hours when available, otherwise average across tasks
        double estSum = Values.dbl(m.get("est_hours"));
        double weighted = Values.dbl(m.get("progress_weighted"));
        double progressSum = Values.dbl(m.get("progress_sum"));
        int progress;
        if (estSum > 0) {
            progress = (int) Math.round(weighted / estSum);
        } else if (taskCount > 0) {
            progress = (int) Math.round(progressSum / taskCount);
        } else {
            progress = 0;
        }
        progress = Math.max(0, Math.min(100, progress));
        m.put("progress", progress);
        m.put("progress_by_count", taskCount > 0 ? (int) Math.round(done * 100.0 / taskCount) : 0);

        // ---- Schedule: planned duration / used / remaining / delay
        java.time.LocalDate today = Values.today0();
        java.time.LocalDate planStart = Values.date(m.get("start_date"));
        java.time.LocalDate planEnd = Values.date(m.get("end_date"));
        java.time.LocalDate actStart = Values.date(m.get("act_start"));
        java.time.LocalDate actEnd = Values.date(m.get("act_end"));
        boolean finished = "Done".equals(Values.str(m.get("status"))) || actEnd != null;

        int planDays = planStart != null && planEnd != null
                ? Math.max(0, Values.daysBetween(planStart, planEnd) + 1) : 0;
        int usedDays = 0;
        if (planStart != null) {
            java.time.LocalDate cursor = finished && actEnd != null ? actEnd : today;
            usedDays = Math.max(0, Values.daysBetween(planStart, cursor));
        }
        int remainDays = planEnd != null ? Values.daysBetween(today, planEnd) : 0;
        int delayDays = 0;
        if (planEnd != null) {
            if (finished && actEnd != null) {
                delayDays = Math.max(0, Values.daysBetween(planEnd, actEnd));
            } else if (!finished) {
                delayDays = Math.max(0, Values.daysBetween(planEnd, today));
            }
        }
        m.put("plan_days", planDays);
        m.put("used_days", usedDays);
        m.put("remain_days", remainDays);
        m.put("delay_days", delayDays);
        // Planned time consumption (share of the schedule elapsed) tells ahead from behind
        int timeUsedPct = planDays > 0 ? Math.min(100, (int) Math.round(usedDays * 100.0 / planDays)) : 0;
        m.put("time_used_pct", timeUsedPct);
        m.put("schedule_gap", progress - timeUsedPct);

        String health;
        if (finished) {
            health = delayDays > 0 ? "Completed Late" : "Completed On Time";
        } else if (delayDays > 0) {
            health = "Overdue";
        } else if (planDays == 0) {
            health = "Unscheduled";
        } else if (progress - timeUsedPct >= 5) {
            health = "Ahead";
        } else if (progress - timeUsedPct <= -20) {
            health = "Critical Delay";
        } else if (progress - timeUsedPct <= -8) {
            health = "Behind";
        } else {
            health = "On Track";
        }
        m.put("health", health);

        int msTotal = Values.i(m.get("ms_total"), 0);
        int msDone = Values.i(m.get("ms_done"), 0);
        m.put("ms_total", msTotal);
        m.put("ms_done", msDone);
        m.put("ms_late", Values.i(m.get("ms_late"), 0));
        m.put("ms_rate", msTotal > 0 ? (int) Math.round(msDone * 100.0 / msTotal) : 0);

        m.put("overdue", Values.i(m.get("overdue"), 0));
        m.put("archived", Values.i(m.get("archived"), 0));
        return m;
    }

    // ------------------------------------------------ per-project stats

    public Map<String, Object> stats(long pid) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("by_category", jdbc.queryForList(
                "SELECT category, COUNT(*) AS cnt, SUM(qty * unit_price) AS amount FROM bom_items "
                        + "WHERE project_id = ? GROUP BY category ORDER BY amount DESC", pid));
        out.put("by_purchase_status", jdbc.queryForList(
                "SELECT purchase_status AS status, COUNT(*) AS cnt, SUM(qty * unit_price) AS amount "
                        + "FROM bom_items WHERE project_id = ? GROUP BY purchase_status", pid));
        out.put("by_supplier", jdbc.queryForList(
                "SELECT COALESCE(NULLIF(supplier, ''), 'Unspecified') AS supplier, SUM(qty * unit_price) AS amount "
                        + "FROM bom_items WHERE project_id = ? "
                        + "GROUP BY COALESCE(NULLIF(supplier, ''), 'Unspecified') ORDER BY amount DESC LIMIT 8", pid));
        out.put("task_by_status", jdbc.queryForList(
                "SELECT status, COUNT(*) AS cnt FROM tasks WHERE project_id = ? GROUP BY status", pid));
        // Phase breakdown: how many tasks each phase holds and how far along they are
        out.put("task_by_phase", jdbc.queryForList(
                "SELECT COALESCE(phase, '') AS phase, COUNT(*) AS cnt, "
                        + "SUM(CASE WHEN status = 'Done' THEN 1 ELSE 0 END) AS done, "
                        + "SUM(CASE WHEN status = 'In Progress' THEN 1 ELSE 0 END) AS doing, "
                        + "SUM(CASE WHEN status = 'To Do' THEN 1 ELSE 0 END) AS todo, "
                        + "SUM(CASE WHEN status = 'Blocked' THEN 1 ELSE 0 END) AS blocked, "
                        + "SUM(COALESCE(est_hours, 0)) AS est_hours, "
                        + "SUM(COALESCE(act_hours, 0)) AS act_hours "
                        + "FROM tasks WHERE project_id = ? GROUP BY COALESCE(phase, '')", pid));
        return out;
    }

    // ------------------------------------------------ internals
}
