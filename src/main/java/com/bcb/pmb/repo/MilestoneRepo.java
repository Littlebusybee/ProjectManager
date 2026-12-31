package com.bcb.pmb.repo;

import com.bcb.pmb.common.DbUtil;
import com.bcb.pmb.common.Values;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Milestone repository: ordered by plan date, undated ones last. */
@Repository
public class MilestoneRepo {

    public static final List<String> FIELDS = List.of("name", "kind", "plan_date", "actual_date",
            "status", "owner", "notes", "sort_order");

    private static final String ORDER =
            " ORDER BY COALESCE(NULLIF(plan_date, ''), '9999-12-31'), sort_order, id";

    private final JdbcTemplate jdbc;

    public MilestoneRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** A project's own milestones are always readable, archived or not. */
    public List<Map<String, Object>> list(Long projectId) {
        return list(projectId, true);
    }

    /**
     * Global list: an archived project takes its milestones with it, exactly like its tasks and BOM rows.
     * Passing a project id means the caller is already inside that project, so nothing is filtered.
     */
    public List<Map<String, Object>> list(Long projectId, boolean includeArchived) {
        if (projectId != null && projectId > 0) {
            return jdbc.queryForList("SELECT * FROM milestones WHERE project_id = ?" + ORDER, projectId);
        }
        if (includeArchived) {
            return jdbc.queryForList("SELECT * FROM milestones" + ORDER);
        }
        return jdbc.queryForList("SELECT m.* FROM milestones m "
                + "JOIN projects p ON p.id = m.project_id AND p.archived = 0" + ORDER);
    }

    public Map<String, Object> get(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM milestones WHERE id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public long insert(long projectId, Map<String, Object> values) {
        StringBuilder cols = new StringBuilder("project_id");
        StringBuilder marks = new StringBuilder("?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        for (String f : FIELDS) {
            if (values.containsKey(f)) {
                cols.append(",").append(f);
                marks.append(",?");
                args.add(values.get(f));
            }
        }
        cols.append(",created_at,updated_at");
        marks.append(",?,?");
        args.add(Values.now());
        args.add(Values.now());
        return DbUtil.insertAndId(jdbc,
                "INSERT INTO milestones(" + cols + ") VALUES(" + marks + ")", args.toArray());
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
        jdbc.update("UPDATE milestones SET " + sets + " WHERE id = ?", args.toArray());
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM milestones WHERE id = ?", id);
    }

    /** Summary: total, achieved, overdue (plan date passed while not achieved). */
    public Map<String, Object> summary(long projectId) {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> r = jdbc.queryForMap(
                "SELECT COUNT(*) AS total,"
                        + " SUM(CASE WHEN status = 'Achieved' THEN 1 ELSE 0 END) AS done,"
                        + " SUM(CASE WHEN status <> 'Achieved' AND status <> 'Cancelled'"
                        + "          AND COALESCE(plan_date,'') <> '' AND plan_date < ? THEN 1 ELSE 0 END) AS late"
                        + " FROM milestones WHERE project_id = ?", Values.today(), projectId);
        out.put("total", Values.i(r.get("total"), 0));
        out.put("done", Values.i(r.get("done"), 0));
        out.put("late", Values.i(r.get("late"), 0));
        int total = Values.i(r.get("total"), 0);
        out.put("rate", total > 0 ? Math.round(Values.i(r.get("done"), 0) * 1000.0 / total) / 10.0 : 0);
        return out;
    }
}
