package com.bcb.pmb.repo;

import com.bcb.pmb.common.DbUtil;
import com.bcb.pmb.common.Values;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Task repository: grouped by phase, ordered by status priority (In Progress > Blocked > To Do > Done). */
@Repository
public class TaskRepo {

    public static final List<String> FIELDS = List.of("phase", "name", "assignee", "status", "priority",
            "plan_start", "plan_end", "act_start", "est_hours", "act_hours", "progress", "notes", "sort_order");
    public static final List<String> NUMERIC = List.of("est_hours", "act_hours");

    /**
     * Manual order wins: tasks are listed project by project in the user's own sort_order,
     * so rows of the same project stay together and up/down moves are always visible.
     */
    private static final String ORDER =
            " ORDER BY t.project_id, COALESCE(t.sort_order, 0), t.id";

    private final JdbcTemplate jdbc;

    public TaskRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Project detail keeps showing an archived project's own tasks. */
    public List<Map<String, Object>> list(Long projectId, String status, String q) {
        return list(projectId, status, q, true);
    }

    /**
     * @param includeArchived false hides every task that belongs to an archived project,
     *                        which is what the global task page and the dashboard use.
     */
    public List<Map<String, Object>> list(Long projectId, String status, String q, boolean includeArchived) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder("SELECT t.* FROM tasks t JOIN projects p ON p.id = t.project_id WHERE 1 = 1 ");
        if (!includeArchived) {
            sql.append(" AND COALESCE(p.archived, 0) = 0 ");
        }
        if (projectId != null && projectId > 0) {
            sql.append(" AND t.project_id = ? ");
            args.add(projectId);
        }
        if (status != null && !status.isEmpty()) {
            sql.append(" AND t.status = ? ");
            args.add(status);
        }
        if (q != null && !q.trim().isEmpty()) {
            String like = Values.like(q);
            sql.append(" AND (LOWER(COALESCE(t.name,'')) LIKE LOWER(?) OR LOWER(COALESCE(t.assignee,'')) LIKE LOWER(?)")
                    .append(" OR LOWER(COALESCE(t.notes,'')) LIKE LOWER(?) OR LOWER(COALESCE(t.phase,'')) LIKE LOWER(?)) ");
            for (int i = 0; i < 4; i++) {
                args.add(like);
            }
        }
        return jdbc.queryForList(sql + ORDER, args.toArray());
    }

    public Map<String, Object> get(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM tasks WHERE id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public long insert(long projectId, Map<String, Object> values) {
        Map<String, Object> v = new LinkedHashMap<>(values);
        v.put("project_id", projectId);
        // A task created directly as "In Progress" records its actual start date automatically
        if ("In Progress".equals(Values.str(v.get("status"))) && Values.str(v.get("act_start")).isEmpty()) {
            v.put("act_start", Values.today());
        }
        if ("Done".equals(Values.str(v.get("status")))) {
            v.put("progress", 100);
            // A task created directly as "Done" also gets a finish date, so "actual finish" is never blank
            if (Values.str(v.get("done_at")).isEmpty()) {
                v.put("done_at", Values.now());
            }
        }
        // A new task is appended after the project's existing rows instead of jumping to the top
        if (!v.containsKey("sort_order") || Values.i(v.get("sort_order"), 0) <= 0) {
            v.put("sort_order", nextSortOrder(projectId));
        }
        StringBuilder cols = new StringBuilder("project_id");
        StringBuilder marks = new StringBuilder("?");
        List<Object> args = new ArrayList<>();
        args.add(projectId);
        for (String f : FIELDS) {
            if (v.containsKey(f)) {
                cols.append(",").append(f);
                marks.append(",?");
                args.add(v.get(f));
            }
        }
        if (v.containsKey("done_at")) {
            cols.append(",done_at");
            marks.append(",?");
            args.add(v.get("done_at"));
        }
        cols.append(",created_at,updated_at");
        marks.append(",?,?");
        args.add(Values.now());
        args.add(Values.now());
        return DbUtil.insertAndId(jdbc,
                "INSERT INTO tasks(" + cols + ") VALUES(" + marks + ")", args.toArray());
    }

    public void update(long id, Map<String, Object> data) {
        if (data.isEmpty()) {
            return;
        }
        StringBuilder sets = new StringBuilder();
        List<Object> args = new ArrayList<>();
        boolean hasStatus = false;
        for (Map.Entry<String, Object> e : data.entrySet()) {
            if (!FIELDS.contains(e.getKey()) && !"done_at".equals(e.getKey())) {
                continue;
            }
            if ("status".equals(e.getKey())) {
                hasStatus = true;
            }
            sets.append(sets.length() == 0 ? "" : ",").append(e.getKey()).append(" = ?");
            args.add(e.getValue());
        }
        if (sets.length() == 0) {
            return;
        }
        if (hasStatus && !data.containsKey("done_at")) {
            sets.append(",done_at = ?");
            args.add(Values.str(data.get("status")).equals("Done") ? Values.now() : "");
        }
        // When a task moves to "In Progress" without an actual start date, fill in today (blanks only)
        if (hasStatus && "In Progress".equals(Values.str(data.get("status")))
                && !data.containsKey("act_start")) {
            sets.append(",act_start = CASE WHEN COALESCE(act_start, '') = '' THEN ? ELSE act_start END");
            args.add(Values.today());
        }
        sets.append(",updated_at = ?");
        args.add(Values.now());
        args.add(id);
        jdbc.update("UPDATE tasks SET " + sets + " WHERE id = ?", args.toArray());
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM tasks WHERE id = ?", id);
    }

    private int nextSortOrder(long projectId) {
        Integer max = jdbc.queryForObject(
                "SELECT COALESCE(MAX(sort_order), 0) FROM tasks WHERE project_id = ?", Integer.class, projectId);
        return (max == null ? 0 : max) + 1;
    }

    /**
     * Moves one task up/down inside its project.
     * Ranks are normalised to 1..n first, so legacy rows that all share sort_order 0 still move correctly.
     *
     * @param samePhase true keeps the swap inside the task's own phase (used by the phase-grouped project view),
     *                  false swaps with the adjacent row in the project's full order
     * @return false when the task is already at that edge
     */
    public boolean move(long id, String dir, boolean samePhase) {
        Map<String, Object> t = get(id);
        if (t == null) {
            return false;
        }
        int step = "up".equalsIgnoreCase(dir) ? -1 : 1;
        long pid = Values.lng(t.get("project_id"));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, phase, COALESCE(sort_order, 0) AS sort_order FROM tasks WHERE project_id = ?"
                        + " ORDER BY COALESCE(sort_order, 0), id", pid);
        for (int i = 0; i < rows.size(); i++) {
            long rowId = Values.lng(rows.get(i).get("id"));
            int rank = i + 1;
            if (Values.i(rows.get(i).get("sort_order"), 0) != rank) {
                jdbc.update("UPDATE tasks SET sort_order = ? WHERE id = ?", rank, rowId);
            }
        }
        int idx = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (Values.lng(rows.get(i).get("id")) == id) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return false;
        }
        String phase = Values.str(rows.get(idx).get("phase"));
        int j = idx + step;
        if (samePhase) {
            while (j >= 0 && j < rows.size() && !Values.str(rows.get(j).get("phase")).equals(phase)) {
                j += step;
            }
        }
        if (j < 0 || j >= rows.size()) {
            return false;
        }
        long otherId = Values.lng(rows.get(j).get("id"));
        jdbc.update("UPDATE tasks SET sort_order = CASE id WHEN ? THEN ? WHEN ? THEN ? END WHERE id IN (?, ?)",
                id, j + 1, otherId, idx + 1, id, otherId);
        return true;
    }

    public int bulk(List<Long> ids, Map<String, Object> patch) {
        if (ids.isEmpty() || patch.isEmpty()) {
            return 0;
        }
        StringBuilder sets = new StringBuilder();
        List<Object> args = new ArrayList<>();
        for (Map.Entry<String, Object> e : patch.entrySet()) {
            if (!FIELDS.contains(e.getKey()) && !"done_at".equals(e.getKey())) {
                continue;
            }
            sets.append(sets.length() == 0 ? "" : ",").append(e.getKey()).append(" = ?");
            args.add(e.getValue());
        }
        if (sets.length() == 0) {
            return 0;
        }
        if (patch.containsKey("status")) {
            String st = Values.str(patch.get("status"));
            if (!patch.containsKey("done_at")) {
                sets.append(",done_at = ?");
                args.add("Done".equals(st) ? Values.now() : "");
            }
            // Bulk-complete must land on 100% exactly like a single edit does
            if ("Done".equals(st) && !patch.containsKey("progress")) {
                sets.append(",progress = ?");
                args.add(100);
            }
            // Reopened rows cannot keep claiming 100%; a row put back in the queue starts from zero
            if (!"Done".equals(st)) {
                sets.append(",progress = CASE WHEN COALESCE(progress, 0) >= 100 THEN ? ELSE COALESCE(progress, 0) END");
                args.add("To Do".equals(st) ? 0 : 99);
            }
            if ("In Progress".equals(st) && !patch.containsKey("act_start")) {
                sets.append(",act_start = CASE WHEN COALESCE(act_start, '') = '' THEN ? ELSE act_start END");
                args.add(Values.today());
            }
        }
        sets.append(",updated_at = ?");
        args.add(Values.now());
        StringBuilder in = new StringBuilder();
        for (Long id : ids) {
            in.append(in.length() == 0 ? "?" : ",?");
            args.add(id);
        }
        jdbc.update("UPDATE tasks SET " + sets + " WHERE id IN (" + in + ")", args.toArray());
        return ids.size();
    }
}
