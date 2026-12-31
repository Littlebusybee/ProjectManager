package com.bcb.pmb.repo;

import com.bcb.pmb.common.DbUtil;
import com.bcb.pmb.common.Values;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** BOM repository: line amount = quantity × unit price (tax included). */
@Repository
public class BomRepo {

    public static final List<String> FIELDS = List.of("code", "name", "spec", "category", "brand",
            "qty", "unit", "unit_price", "supplier", "purchase_status", "lead_days", "quote_date",
            "notes", "sort_order");
    public static final List<String> NUMERIC = List.of("qty", "unit_price", "lead_days");

    private final JdbcTemplate jdbc;

    public BomRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Map<String, Object>> list(Long projectId, String category, String status, String q) {
        return list(projectId, category, status, q, true);
    }

    /**
     * @param includeArchived false hides BOM rows of archived projects, so an archived project
     *                        disappears from the global BOM page and its totals as well
     */
    public List<Map<String, Object>> list(Long projectId, String category, String status, String q,
                                          boolean includeArchived) {
        List<Object> args = new ArrayList<>();
        StringBuilder sql = new StringBuilder(
                "SELECT b.* FROM bom_items b JOIN projects p ON p.id = b.project_id WHERE 1 = 1 ");
        if (!includeArchived) {
            sql.append(" AND COALESCE(p.archived, 0) = 0 ");
        }
        if (projectId != null && projectId > 0) {
            sql.append(" AND b.project_id = ? ");
            args.add(projectId);
        }
        if (category != null && !category.isEmpty()) {
            sql.append(" AND b.category = ? ");
            args.add(category);
        }
        if (status != null && !status.isEmpty()) {
            sql.append(" AND b.purchase_status = ? ");
            args.add(status);
        }
        if (q != null && !q.trim().isEmpty()) {
            String like = Values.like(q);
            sql.append(" AND (LOWER(COALESCE(b.name,'')) LIKE LOWER(?) OR LOWER(COALESCE(b.code,'')) LIKE LOWER(?)")
                    .append(" OR LOWER(COALESCE(b.spec,'')) LIKE LOWER(?) OR LOWER(COALESCE(b.supplier,'')) LIKE LOWER(?)")
                    .append(" OR LOWER(COALESCE(b.notes,'')) LIKE LOWER(?)) ");
            for (int i = 0; i < 5; i++) {
                args.add(like);
            }
        }
        sql.append(" ORDER BY b.sort_order, b.id");
        List<Map<String, Object>> rows = jdbc.queryForList(sql.toString(), args.toArray());
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add(withAmount(r));
        }
        return out;
    }

    public Map<String, Object> get(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM bom_items WHERE id = ?", id);
        return rows.isEmpty() ? null : withAmount(rows.get(0));
    }

    /** Newest line that used this name, so re-adding a known part can copy its other details. */
    public Map<String, Object> latestByName(String name) {
        String v = name == null ? "" : name.trim();
        if (v.isEmpty()) {
            return null;
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM bom_items WHERE LOWER(TRIM(name)) = LOWER(?) ORDER BY id DESC LIMIT 1", v);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /**
     * Text values already used on any line, newest first, so the add-item form can offer them
     * instead of making people retype the same supplier or spec. Whole words only: a value that
     * differs in case or spacing is collapsed to the first (newest) spelling seen.
     */
    public Map<String, List<String>> suggestions(int perField) {
        List<String> fields = List.of("name", "code", "spec", "brand", "supplier");
        Map<String, LinkedHashSet<String>> picked = new LinkedHashMap<>();
        for (String f : fields) {
            picked.put(f, new LinkedHashSet<>());
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT name, code, spec, brand, supplier FROM bom_items ORDER BY id DESC LIMIT 800");
        for (Map<String, Object> r : rows) {
            for (String f : fields) {
                LinkedHashSet<String> bucket = picked.get(f);
                if (bucket.size() >= perField) {
                    continue;
                }
                String v = Values.str(r.get(f)).trim();
                if (v.isEmpty()) {
                    continue;
                }
                boolean dup = false;
                for (String seen : bucket) {
                    if (seen.equalsIgnoreCase(v)) {
                        dup = true;
                        break;
                    }
                }
                if (!dup) {
                    bucket.add(v);
                }
            }
        }
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (String f : fields) {
            out.put(f, new ArrayList<>(picked.get(f)));
        }
        return out;
    }

    public Map<String, Object> withAmount(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>(r);
        m.put("qty", Values.dbl(m.get("qty")));
        m.put("unit_price", Values.dbl(m.get("unit_price")));
        m.put("amount", Values.round2(Values.dbl(m.get("qty")) * Values.dbl(m.get("unit_price"))));
        return m;
    }

    public long insert(long projectId, Map<String, Object> values) {
        Map<String, Object> v = new LinkedHashMap<>(values);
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
        cols.append(",created_at,updated_at");
        marks.append(",?,?");
        args.add(Values.now());
        args.add(Values.now());
        return DbUtil.insertAndId(jdbc,
                "INSERT INTO bom_items(" + cols + ") VALUES(" + marks + ")", args.toArray());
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
        jdbc.update("UPDATE bom_items SET " + sets + " WHERE id = ?", args.toArray());
    }

    public void delete(long id) {
        jdbc.update("DELETE FROM bom_items WHERE id = ?", id);
    }

    public int bulk(List<Long> ids, Map<String, Object> patch) {
        if (ids.isEmpty() || patch.isEmpty()) {
            return 0;
        }
        StringBuilder sets = new StringBuilder();
        List<Object> args = new ArrayList<>();
        for (Map.Entry<String, Object> e : patch.entrySet()) {
            if (!FIELDS.contains(e.getKey())) {
                continue;
            }
            sets.append(sets.length() == 0 ? "" : ",").append(e.getKey()).append(" = ?");
            args.add(e.getValue());
        }
        if (sets.length() == 0) {
            return 0;
        }
        sets.append(",updated_at = ?");
        args.add(Values.now());
        StringBuilder in = new StringBuilder();
        for (Long id : ids) {
            in.append(in.length() == 0 ? "?" : ",?");
            args.add(id);
        }
        jdbc.update("UPDATE bom_items SET " + sets + " WHERE id IN (" + in + ")", args.toArray());
        return ids.size();
    }

    public void deleteByProject(long projectId) {
        jdbc.update("DELETE FROM bom_items WHERE project_id = ?", projectId);
    }
}
