package com.bcb.pmb.repo;

import com.bcb.pmb.common.DbUtil;
import com.bcb.pmb.common.Values;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** System data: settings, dictionaries, users, activity log. */
@Repository
public class SystemRepo {

    private static final String MISS = "\u0000";
    private final JdbcTemplate jdbc;
    private final Map<String, String> cache = new ConcurrentHashMap<>();

    public SystemRepo(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------ settings

    public String get(String key, String def) {
        String v = cache.get(key);
        if (v == null) {
            List<Map<String, Object>> rows = jdbc.queryForList("SELECT value FROM settings WHERE key = ?", key);
            v = rows.isEmpty() ? MISS : Values.str(rows.get(0).get("value"));
            cache.put(key, v);
        }
        return MISS.equals(v) ? def : v;
    }

    public boolean getBool(String key, boolean def) {
        return "1".equals(get(key, def ? "1" : "0"));
    }

    public void set(String key, String value) {
        int n = jdbc.update("UPDATE settings SET value = ? WHERE key = ?", value, key);
        if (n == 0) {
            try {
                jdbc.update("INSERT INTO settings(key, value) VALUES(?, ?)", key, value);
            } catch (RuntimeException e) {
                jdbc.update("UPDATE settings SET value = ? WHERE key = ?", value, key);
            }
        }
        cache.put(key, value == null ? MISS : value);
    }

    public Map<String, String> allSettings() {
        Map<String, String> m = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT key, value FROM settings")) {
            m.put(Values.str(r.get("key")), Values.str(r.get("value")));
        }
        return m;
    }

    // ------------------------------------------------ log

    public void log(String user, String action, String entity, Long entityId, String detail) {
        jdbc.update("INSERT INTO activity(ts, username, action, entity, entity_id, detail) VALUES(?,?,?,?,?,?)",
                Values.now(), user, action, entity, entityId, detail == null ? "" : detail);
    }

    public List<Map<String, Object>> activities(int limit) {
        return jdbc.queryForList("SELECT * FROM activity ORDER BY id DESC LIMIT ?", limit);
    }

    // ------------------------------------------------ dictionaries

    public Map<String, List<String>> dicts() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT kind, value FROM dict ORDER BY kind, sort_order, value")) {
            out.computeIfAbsent(Values.str(r.get("kind")), k -> new ArrayList<>())
                    .add(Values.str(r.get("value")));
        }
        return out;
    }

    /**
     * Options for the UI: {@code {kind: [{v: "In Progress", zh: "进行中"}]}}.
     * {@code v} is the stored key; {@code zh} is the Chinese display label and falls back
     * to {@code v} for options the user added themselves (they only type one name).
     */
    public Map<String, List<Map<String, Object>>> dictOptions() {
        Map<String, List<Map<String, Object>>> out = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT kind, value, label_zh FROM dict ORDER BY kind, sort_order, value")) {
            String v = Values.str(r.get("value"));
            String zh = Values.str(r.get("label_zh"));
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("v", v);
            item.put("zh", zh.isEmpty() ? v : zh);
            out.computeIfAbsent(Values.str(r.get("kind")), k -> new ArrayList<>()).add(item);
        }
        return out;
    }

    public boolean dictExists(String kind, String value) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM dict WHERE kind = ? AND value = ?",
                Integer.class, kind, value);
        return n != null && n > 0;
    }

    public void addDict(String kind, String value) {
        addDict(kind, value, null);
    }

    /** Insert an option; {@code labelZh} may be null for user-defined entries. */
    public void addDict(String kind, String value, String labelZh) {
        if (!dictExists(kind, value)) {
            jdbc.update("INSERT INTO dict(kind, value, label_zh, sort_order) VALUES(?,?,?,?)",
                    kind, value, labelZh, 999);
        } else if (labelZh != null && !labelZh.isEmpty()) {
            jdbc.update("UPDATE dict SET label_zh = ? WHERE kind = ? AND value = ? AND COALESCE(label_zh, '') = ''",
                    labelZh, kind, value);
        }
    }

    /** Fill in the Chinese label of a built-in option that has none yet; never re-adds deleted options. */
    public void backfillDictLabel(String kind, String value, String labelZh) {
        if (labelZh == null || labelZh.isEmpty()) {
            return;
        }
        jdbc.update("UPDATE dict SET label_zh = ? WHERE kind = ? AND value = ? AND COALESCE(label_zh, '') = ''",
                labelZh, kind, value);
    }

    public void delDict(String kind, String value) {
        jdbc.update("DELETE FROM dict WHERE kind = ? AND value = ?", kind, value);
    }

    // ------------------------------------------------ users

    public List<Map<String, Object>> users() {
        return jdbc.queryForList("SELECT id, username, display_name, role, must_change, lang, created_at, last_login "
                + "FROM users ORDER BY id");
    }

    public void setUserLang(long id, String lang) {
        if (id > 0) {
            String v = "zh".equalsIgnoreCase(lang) ? "zh" : ("en".equalsIgnoreCase(lang) ? "en" : "");
            jdbc.update("UPDATE users SET lang = ? WHERE id = ?", v, id);
        }
    }

    public Map<String, Object> findByUsername(String username) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM users WHERE username = ?", username);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Map<String, Object> findById(long id) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM users WHERE id = ?", id);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public long countUsers() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        return n == null ? 0 : n;
    }

    public long countProjects() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM projects", Integer.class);
        return n == null ? 0 : n;
    }

    public void updatePassword(long id, String hash, boolean mustChange) {
        jdbc.update("UPDATE users SET pwd_hash = ?, must_change = ? WHERE id = ?", hash, mustChange ? 1 : 0, id);
    }

    public void touchLogin(long id) {
        jdbc.update("UPDATE users SET last_login = ? WHERE id = ?", Values.now(), id);
    }

    public long insertUser(String username, String displayName, String hash, String role, boolean mustChange) {
        return DbUtil.insertAndId(jdbc,
                "INSERT INTO users(username, display_name, pwd_hash, role, must_change, created_at) "
                        + "VALUES(?,?,?,?,?,?)",
                username, displayName, hash, role, mustChange ? 1 : 0, Values.now());
    }

    public void updateUser(long id, String displayName, String role, String hash) {
        if (hash != null) {
            jdbc.update("UPDATE users SET display_name = ?, role = ?, pwd_hash = ?, must_change = 1 WHERE id = ?",
                    displayName, role, hash, id);
        } else {
            jdbc.update("UPDATE users SET display_name = ?, role = ? WHERE id = ?", displayName, role, id);
        }
    }

    public void deleteUser(long id) {
        jdbc.update("DELETE FROM users WHERE id = ?", id);
    }
}
