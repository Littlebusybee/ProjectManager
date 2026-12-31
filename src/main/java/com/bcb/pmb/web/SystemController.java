package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.PasswordService;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.security.AuthInterceptor;
import com.bcb.pmb.security.SessionUser;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** System management: dictionaries, users, settings, log, backup. */
@RestController
@RequestMapping("/api")
public class SystemController {

    private static final Logger log = LoggerFactory.getLogger(SystemController.class);

    /** Set from the build so the UI never reports a stale hand-written number. */
    @Value("${pmb.version:dev}")
    private String appVersion;

    private final SystemRepo repo;
    private final PasswordService passwords;
    private final JdbcTemplate jdbc;

    @Value("${pmb.backend:sqlite}")
    private String backend;

    @Value("${pmb.data-dir:./data}")
    private String dataDir;

    @Value("${spring.datasource.url:}")
    private String dsUrl;

    @Value("${spring.datasource.username:}")
    private String dsUser;

    @Value("${spring.datasource.password:}")
    private String dsPass;

    public SystemController(SystemRepo repo, PasswordService passwords, JdbcTemplate jdbc) {
        this.repo = repo;
        this.passwords = passwords;
        this.jdbc = jdbc;
    }

    // ------------------------------------------------ dictionaries

    @GetMapping("/dict")
    public Map<String, List<Map<String, Object>>> dict() {
        return repo.dictOptions();
    }

    /** Only the groups the interface knows about; anything else would render as a raw key. */
    private static final List<String> DICT_KINDS = List.of("bom_category", "milestone_kind",
            "milestone_status", "phase", "priority", "project_status", "purchase_status",
            "task_status", "unit");

    @PostMapping("/dict")
    public Map<String, Object> addDict(@RequestBody Map<String, Object> body) {
        String kind = Values.str(body.get("kind")).trim();
        String value = Values.str(body.get("value")).trim();
        if (kind.isEmpty() || value.isEmpty()) {
            throw new ApiException("error.dict_incomplete");
        }
        if (!DICT_KINDS.contains(kind)) {
            throw new ApiException("error.dict_kind", 400, kind);
        }
        if (repo.dictExists(kind, value)) {
            throw new ApiException("error.dict_exists", 400, value);
        }
        repo.addDict(kind, value, Values.str(body.get("label_zh")));
        return Map.of("ok", true);
    }

    @DeleteMapping("/dict")
    public Map<String, Object> delDict(@RequestParam String kind, @RequestParam String value) {
        repo.delDict(kind, value);
        return Map.of("ok", true);
    }

    // ------------------------------------------------ users

    @GetMapping("/users")
    public List<Map<String, Object>> users() {
        return repo.users();
    }

    @PostMapping("/users")
    public Map<String, Object> addUser(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        String username = Values.str(body.get("username")).trim();
        String password = Values.str(body.get("password"));
        String role = Values.str(body.get("role"), "editor");
        if (username.isEmpty()) {
            throw new ApiException("error.username_required");
        }
        if (password.length() < 8) {
            throw new ApiException("error.password_min");
        }
        if (!List.of("admin", "editor", "viewer").contains(role)) {
            throw new ApiException("error.invalid_role");
        }
        if (repo.findByUsername(username) != null) {
            throw new ApiException("error.user_exists");
        }
        long id = repo.insertUser(username, Values.str(body.get("display_name"), username),
                passwords.hash(password), role, true);
        repo.log(AuthInterceptor.user(req).username(), "Add User", "user", id, username);
        return Map.of("id", id);
    }

    @PutMapping("/users/{id}")
    public Map<String, Object> updateUser(@PathVariable long id, @RequestBody Map<String, Object> body,
                                          HttpServletRequest req) {
        Map<String, Object> row = repo.findById(id);
        if (row == null) {
            throw new ApiException("error.user_not_found", 404);
        }
        String displayName = body.containsKey("display_name")
                ? Values.str(body.get("display_name")) : Values.str(row.get("display_name"));
        String role = body.containsKey("role") ? Values.str(body.get("role")) : Values.str(row.get("role"));
        if (!List.of("admin", "editor", "viewer").contains(role)) {
            throw new ApiException("error.invalid_role");
        }
        String hash = null;
        String pwd = Values.str(body.get("password"));
        if (!pwd.isEmpty()) {
            if (pwd.length() < 8) {
                throw new ApiException("error.password_min");
            }
            hash = passwords.hash(pwd);
        }
        // Never leave the system without an administrator
        if ("admin".equals(Values.str(row.get("role"))) && !"admin".equals(role) && adminCount() <= 1) {
            throw new ApiException("error.last_admin", 400);
        }
        repo.updateUser(id, displayName, role, hash);
        repo.log(AuthInterceptor.user(req).username(), "Update User", "user", id, displayName);
        return Map.of("ok", true);
    }

    @DeleteMapping("/users/{id}")
    public Map<String, Object> deleteUser(@PathVariable long id, HttpServletRequest req) {
        Map<String, Object> row = repo.findById(id);
        if (row == null) {
            throw new ApiException("error.user_not_found", 404);
        }
        if ("admin".equals(Values.str(row.get("username")))) {
            throw new ApiException("error.admin_undeletable");
        }
        SessionUser me = AuthInterceptor.user(req);
        if (me.id() == id) {
            throw new ApiException("error.self_delete");
        }
        if ("admin".equals(Values.str(row.get("role"))) && adminCount() <= 1) {
            throw new ApiException("error.last_admin", 400);
        }
        repo.deleteUser(id);
        repo.log(me.username(), "Delete User", "user", id, Values.str(row.get("username")));
        return Map.of("ok", true);
    }

    // ------------------------------------------------ settings

    @GetMapping("/settings")
    public Map<String, Object> settings(HttpServletRequest req) {
        SessionUser me = AuthInterceptor.maybeUser(req);
        boolean admin = me != null && me.isAdmin();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("domain_title", repo.get("domain_title", "Project & BOM Manager"));
        out.put("auth_disabled", repo.getBool("auth_disabled", false));
        out.put("default_labor_rate", repo.get("default_labor_rate", "0"));
        out.put("app_version", appVersion);
        out.put("backend", backend);
        // The storage location and the raw setting table are administrative details
        out.put("db_path", admin ? ("sqlite".equals(backend)
                ? Paths.get(dataDir).toAbsolutePath().normalize().resolve("prjmngbom.db").toString()
                : dsUrl) : "");
        out.put("all", admin ? repo.allSettings() : Map.of());
        return out;
    }

    private int adminCount() {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE role = 'admin'", Integer.class);
        return n == null ? 0 : n;
    }

    @PutMapping("/settings")
    public Map<String, Object> saveSettings(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        for (String k : List.of("domain_title", "auth_disabled", "default_labor_rate")) {
            if (body.containsKey(k)) {
                Object v = body.get(k);
                if ("auth_disabled".equals(k)) {
                    repo.set(k, Values.i(v, 0) == 1 ? "1" : "0");
                } else {
                    repo.set(k, Values.str(v));
                }
            }
        }
        repo.log(AuthInterceptor.user(req).username(), "Change Settings", "settings", null,
                String.join(",", body.keySet()));
        return Map.of("ok", true);
    }

    // ------------------------------------------------ log

    @GetMapping("/activity")
    public List<Map<String, Object>> activity(@RequestParam(defaultValue = "50") int limit) {
        return repo.activities(Math.max(1, Math.min(limit, 500)));
    }

    // ------------------------------------------------ backup

    @GetMapping("/backup")
    public ResponseEntity<byte[]> backup() {
        try {
            byte[] data;
            String filename;
            if ("postgres".equals(backend)) {
                Path tmp = Files.createTempFile("pmb-pg-", ".dump");
                dumpPostgres(tmp);
                data = Files.readAllBytes(tmp);
                Files.deleteIfExists(tmp);
                filename = "pmb-" + Values.today() + ".dump";
            } else {
                Path dir = Paths.get(dataDir).toAbsolutePath().normalize();
                Files.createDirectories(dir);
                Path tmp = dir.resolve("backup-" + System.currentTimeMillis() + ".db");
                jdbc.execute("VACUUM INTO '" + tmp.toString().replace("'", "''") + "'");
                data = Files.readAllBytes(tmp);
                Files.deleteIfExists(tmp);
                filename = "pmb-" + Values.today() + ".db";
            }
            String encoded = URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION,
                            "attachment; filename=\"pmb.db\"; filename*=UTF-8''" + encoded)
                    .contentType(MediaType.APPLICATION_OCTET_STREAM)
                    .body(data);
        } catch (IOException e) {
            throw new ApiException("error.backup_failed", 500, e.getMessage());
        }
    }

    private void dumpPostgres(Path target) {
        try {
            String url = dsUrl.replaceFirst("^jdbc:", "");
            URI uri = URI.create(url);
            String db = uri.getPath() == null ? "pmb" : uri.getPath().replaceFirst("^/", "");
            List<String> cmd = new ArrayList<>(List.of("pg_dump", "-Fc",
                    "-h", uri.getHost() == null ? "127.0.0.1" : uri.getHost(),
                    "-p", String.valueOf(uri.getPort() < 1 ? 5432 : uri.getPort()),
                    "-U", dsUser, "-d", db, "-f", target.toString()));
            ProcessBuilder pb = new ProcessBuilder(cmd);
            if (!dsPass.isEmpty()) {
                pb.environment().put("PGPASSWORD", dsPass);
            }
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(120, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                throw new ApiException("error.pgdump_timeout", 500);
            }
            if (p.exitValue() != 0) {
                log.error("pg_dump failed: {}", output);
                throw new ApiException("error.pgdump_failed", 500);
            }
        } catch (IOException | InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException("error.pgdump_invoke", 500, e.getMessage());
        }
    }
}
