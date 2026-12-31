package com.bcb.pmb.config;

import com.bcb.pmb.common.PasswordService;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.BomRepo;
import com.bcb.pmb.repo.MilestoneRepo;
import com.bcb.pmb.repo.ProjectRepo;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.repo.TaskRepo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** First-run initialization: dictionaries, built-in admin, optional demo data. */
@Component
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    /** Built-in options: English key used in data and the API -> Chinese display label. */
    private static final Map<String, Map<String, String>> DICTS = new LinkedHashMap<>();

    static {
        DICTS.put("project_status", dict(
                "Initiated", "立项",
                "In Progress", "进行中",
                "On Hold", "暂停",
                "Done", "已完成",
                "Archived", "已归档"));
        DICTS.put("task_status", dict(
                "To Do", "待办",
                "In Progress", "进行中",
                "Blocked", "阻塞",
                "Done", "已完成"));
        DICTS.put("purchase_status", dict(
                "To Quote", "待询价",
                "Quoted", "已询价",
                "Ordered", "已下单",
                "Received", "已到货",
                "In Stock", "已入库",
                "Cancelled", "已取消"));
        DICTS.put("priority", dict(
                "High", "高",
                "Medium", "中",
                "Low", "低"));
        DICTS.put("phase", dict(
                "Requirements", "需求",
                "Design", "方案设计",
                "Procurement", "采购",
                "Machining", "加工/外协",
                "Assembly", "装配",
                "Commissioning", "调试",
                "Delivery", "交付",
                "Operations", "运维",
                "Ungrouped", "未分组"));
        DICTS.put("milestone_kind", dict(
                "Design Review", "方案评审",
                "Prototyping", "打样",
                "Arrival", "到货",
                "Integration", "联调",
                "Delivery", "交付",
                "Acceptance", "验收",
                "Payment", "回款",
                "Other", "其他"));
        DICTS.put("milestone_status", dict(
                "Not Started", "未开始",
                "In Progress", "进行中",
                "Achieved", "已达成",
                "Delayed", "已延期",
                "Cancelled", "已取消"));
        DICTS.put("bom_category", dict(
                "Electronics", "电子元件",
                "Mechanical", "结构件",
                "Cables", "线材线束",
                "Fasteners", "五金标准件",
                "Outsourced", "外协加工",
                "Packaging", "包材",
                "Software", "软件/授权",
                "Other", "其他"));
        DICTS.put("unit", dict(
                "pcs", "个",
                "set", "套",
                "m", "米",
                "lot", "批"));
    }

    /**
     * Legacy Chinese values found in databases created before 1.2.0 -> English keys.
     * Key format: {@code dictKind|table.column|table.column|dict} where {@code dict} means
     * the same mapping also applies to rows of the {@code dict} table.
     */
    private static final Map<String, Map<String, String>> LEGACY = new LinkedHashMap<>();

    static {
        LEGACY.put("project_status|projects.status|dict", dict(
                "立项", "Initiated",
                "进行中", "In Progress",
                "暂停", "On Hold",
                "已完成", "Done",
                "已归档", "Archived"));
        LEGACY.put("priority|projects.priority|tasks.priority|dict", dict(
                "高", "High",
                "中", "Medium",
                "低", "Low"));
        LEGACY.put("phase|tasks.phase|dict", dict(
                "需求", "Requirements",
                "方案设计", "Design",
                "采购", "Procurement",
                "加工/外协", "Machining",
                "装配", "Assembly",
                "调试", "Commissioning",
                "交付", "Delivery",
                "运维", "Operations",
                "未分组", "Ungrouped"));
        LEGACY.put("task_status|tasks.status|dict", dict(
                "待办", "To Do",
                "进行中", "In Progress",
                "阻塞", "Blocked",
                "已完成", "Done"));
        LEGACY.put("milestone_kind|milestones.kind|dict", dict(
                "方案评审", "Design Review",
                "打样", "Prototyping",
                "到货", "Arrival",
                "联调", "Integration",
                "交付", "Delivery",
                "验收", "Acceptance",
                "回款", "Payment",
                "其他", "Other",
                "节点", "Other"));
        LEGACY.put("milestone_status|milestones.status|dict", dict(
                "未开始", "Not Started",
                "进行中", "In Progress",
                "已达成", "Achieved",
                "已延期", "Delayed",
                "已取消", "Cancelled"));
        LEGACY.put("bom_category|bom_items.category|dict", dict(
                "电子元件", "Electronics",
                "结构件", "Mechanical",
                "线材线束", "Cables",
                "五金标准件", "Fasteners",
                "外协加工", "Outsourced",
                "包材", "Packaging",
                "软件/授权", "Software",
                "其他", "Other",
                "未分类", "Other"));
        LEGACY.put("purchase_status|bom_items.purchase_status|dict", dict(
                "待询价", "To Quote",
                "已询价", "Quoted",
                "已下单", "Ordered",
                "已到货", "Received",
                "已入库", "In Stock",
                "已取消", "Cancelled"));
        LEGACY.put("unit|bom_items.unit|dict", dict(
                "个", "pcs",
                "片", "pcs",
                "只", "pcs",
                "套", "set",
                "米", "m",
                "批", "lot"));
    }

    private static Map<String, String> dict(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            m.put(pairs[i], pairs[i + 1]);
        }
        return m;
    }

    private final SystemRepo repo;
    private final PasswordService passwords;
    private final ProjectRepo projects;
    private final TaskRepo tasks;
    private final BomRepo bom;
    private final MilestoneRepo milestones;
    private final JdbcTemplate jdbc;

    @Value("${pmb.demo:true}")
    private boolean demo;

    @Value("${pmb.data-dir:./data}")
    private String dataDir;

    public DataInitializer(SystemRepo repo, PasswordService passwords, ProjectRepo projects,
                           TaskRepo tasks, BomRepo bom, MilestoneRepo milestones, JdbcTemplate jdbc) {
        this.repo = repo;
        this.passwords = passwords;
        this.projects = projects;
        this.tasks = tasks;
        this.bom = bom;
        this.milestones = milestones;
        this.jdbc = jdbc;
    }

    @Override
    public void run(ApplicationArguments args) {
        migrate();

        Map<String, List<String>> existing = repo.dicts();
        for (Map.Entry<String, Map<String, String>> e : DICTS.entrySet()) {
            List<String> have = existing.get(e.getKey());
            if (have == null) {
                for (Map.Entry<String, String> opt : e.getValue().entrySet()) {
                    repo.addDict(e.getKey(), opt.getKey(), opt.getValue());
                }
            } else {
                // The dictionary exists: only fill in missing Chinese labels, never resurrect deleted options
                for (Map.Entry<String, String> opt : e.getValue().entrySet()) {
                    if (have.contains(opt.getKey())) {
                        repo.backfillDictLabel(e.getKey(), opt.getKey(), opt.getValue());
                    }
                }
            }
        }

        boolean firstRun = repo.countUsers() == 0;
        if (firstRun) {
            repo.insertUser("admin", "Administrator", passwords.hash("admin123"), "admin", true);
            repo.set("domain_title", "Project & BOM Manager");
            log.warn("Built-in admin created as admin / admin123 — change the password right after signing in");
        }

        applyInstallerPassword();

        // The demo project belongs to the first start of a database only. A database that was already
        // in use is never seeded again, so deleting every project stays deleted.
        boolean demoSeeded = repo.getBool("demo_seeded", false);
        if (!demoSeeded && !firstRun) {
            repo.set("demo_seeded", "1");
            demoSeeded = true;
        }
        if (demo && !demoSeeded && firstRun) {
            seedDemo();
            repo.set("demo_seeded", "1");
            log.info("Demo project seeded (disable with PMB_DEMO=false)");
        }
    }

    /**
     * The Windows installer writes the password the user typed to this file before it starts the service;
     * it is applied to the admin account once and deleted right away. The file can only be created by
     * administrators of the machine, because the data directory grants write access to them alone.
     */
    private void applyInstallerPassword() {
        Path file = Paths.get(dataDir, "reset-admin-password.txt");
        if (!Files.exists(file)) {
            return;
        }
        try {
            String pwd = Files.readString(file, StandardCharsets.UTF_8).trim();
            Files.deleteIfExists(file);
            if (pwd.length() < 8) {
                log.warn("installer password ignored: shorter than 8 characters");
                return;
            }
            Map<String, Object> admin = repo.findByUsername("admin");
            if (admin == null) {
                log.warn("installer password ignored: no admin account");
                return;
            }
            repo.updatePassword(((Number) admin.get("id")).longValue(), passwords.hash(pwd), false);
            log.info("administrator password set by the installer, the account can sign in with it now");
        } catch (Exception e) {
            log.warn("installer password could not be applied: {}", e.getMessage());
        }
    }

    /** Upgrades an existing database: adds missing columns and tables (idempotent; a failure means it already exists). */
    private void migrate() {
        String[] stmts = {
                "ALTER TABLE projects ADD COLUMN act_start TEXT",
                "ALTER TABLE projects ADD COLUMN act_end TEXT",
                "ALTER TABLE projects ADD COLUMN prev_status TEXT DEFAULT ''",
                "ALTER TABLE tasks ADD COLUMN act_start TEXT",
                "ALTER TABLE dict ADD COLUMN label_zh TEXT",
                "ALTER TABLE users ADD COLUMN lang TEXT DEFAULT ''"
        };
        for (String sql : stmts) {
            try {
                jdbc.execute(sql);
                log.info("schema upgrade: {}", sql);
            } catch (Exception ignore) {
                // column already exists
            }
        }
        try {
            jdbc.execute("CREATE INDEX IF NOT EXISTS idx_milestones_project ON milestones(project_id)");
        } catch (Exception ignore) {
            // the table may not exist yet; schema initialization covers it
        }
        try {
            int n = jdbc.update("UPDATE tasks SET done_at = COALESCE(NULLIF(plan_end, ''), ?)"
                    + " WHERE status = 'Done' AND COALESCE(done_at, '') = ''", Values.today());
            if (n > 0) {
                log.info("schema backfill: {} completed tasks got an actual finish date", n);
            }
        } catch (Exception ignore) {
            // ignore broken legacy schemas
        }
        migrateLegacyValues();
        translateDemoSeed();
        translateLegacyActivity();
        clampActualHours();
        syncArchivedStatus();
        try {
            jdbc.update("UPDATE users SET display_name = ? WHERE username = ? AND display_name = ?",
                    "Administrator", "admin", "管理员");
        } catch (Exception ignore) {
            // users table missing on a very old schema
        }
    }

    /**
     * Rewrites Chinese dictionary values left behind by pre-1.2.0 databases.
     *
     * <p>Idempotent: after the first pass no Chinese value matches any more, so later starts
     * are no-ops. The English key is the storage format from 1.2.0 on; Chinese only shows up
     * in the UI through {@code dict.label_zh}.
     */
    private void migrateLegacyValues() {
        int touched = 0;
        for (Map.Entry<String, Map<String, String>> e : LEGACY.entrySet()) {
            String[] head = e.getKey().split("\\|");
            String kind = head[0];
            boolean alsoDict = false;
            for (int i = 1; i < head.length; i++) {
                String target = head[i];
                if ("dict".equals(target)) {
                    alsoDict = true;
                    continue;
                }
                int dot = target.indexOf('.');
                if (dot < 0) {
                    continue;
                }
                String table = target.substring(0, dot);
                String column = target.substring(dot + 1);
                for (Map.Entry<String, String> v : e.getValue().entrySet()) {
                    try {
                        touched += jdbc.update("UPDATE " + table + " SET " + column
                                + " = ? WHERE " + column + " = ?", v.getValue(), v.getKey());
                    } catch (Exception ignore) {
                        // table or column missing on a very old schema
                    }
                }
            }
            if (alsoDict) {
                for (Map.Entry<String, String> v : e.getValue().entrySet()) {
                    try {
                        touched += migrateDictRow(kind, v.getKey(), v.getValue());
                    } catch (Exception ignore) {
                        // dict table missing or blocked by a constraint; keep going
                    }
                }
            }
        }
        if (touched > 0) {
            log.info("dictionary migration: {} rows moved from Chinese to English keys", touched);
        }
    }

    /** Rename one legacy dictionary row, keeping the old Chinese text as its label. */
    private int migrateDictRow(String kind, String zh, String en) {
        Integer zhRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dict WHERE kind = ? AND value = ?", Integer.class, kind, zh);
        if (zhRows == null || zhRows == 0) {
            return 0;
        }
        Integer enRows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM dict WHERE kind = ? AND value = ?", Integer.class, kind, en);
        if (enRows != null && enRows > 0) {
            // The English row is already there (an earlier run migrated it): drop the duplicate
            return jdbc.update("DELETE FROM dict WHERE kind = ? AND value = ?", kind, zh);
        }
        return jdbc.update("UPDATE dict SET value = ?, label_zh = ? WHERE kind = ? AND value = ?",
                en, zh, kind, zh);
    }

    /**
     * Translates the Chinese demo project seeded by pre-1.2.0 releases.
     *
     * <p>Every rewrite is pinned to the demo project ({@code DEMO-001}) and to the exact text
     * that release seeded, so a project the user renamed — or any real content — is never
     * touched. Idempotent: after the first pass nothing matches any more.
     */
    private void translateDemoSeed() {
        List<Long> ids;
        try {
            ids = jdbc.queryForList("SELECT id FROM projects WHERE code = ? AND name = ?",
                    Long.class, "DEMO-001", "智能配电箱控制单元");
        } catch (Exception ignore) {
            return;
        }
        if (ids == null || ids.isEmpty()) {
            return;
        }
        long pid = ids.get(0);
        int n = 0;
        n += jdbc.update("UPDATE projects SET name = ?, customer = ?, owner = ?, description = ?"
                        + " WHERE id = ? AND name = ?",
                "Smart Distribution Box Controller", "Demo Customer", "Zhang",
                "Demo project for task and BOM cost reporting; safe to delete.",
                pid, "智能配电箱控制单元");

        String[][] taskFixes = {
                {"客户需求确认与规格书", "Customer Requirements & Specification", "张工", "Zhang"},
                {"电气原理图设计", "Electrical Schematic Design", "李工", "Li"},
                {"主控与驱动器件采购", "MCU & Driver Sourcing", "王工", "Wang"},
                {"样机装配", "Prototype Assembly", "赵工", "Zhao"},
                {"联调与老化试验", "Integration & Burn-in Test", "李工", "Li"}
        };
        for (String[] f : taskFixes) {
            n += jdbc.update("UPDATE tasks SET name = ?, assignee = ? WHERE project_id = ? AND name = ?",
                    f[1], f[3], pid, f[0]);
        }

        String[][] msFixes = {
                {"方案评审通过", "Design Review Passed", "张工", "Zhang", "原理图与 BOM 定型", "Schematic & BOM Frozen"},
                {"结构件与 PCB 到货", "Enclosure & PCB Arrival", "王工", "Wang", "钣金件晚到 7 天", "Sheet metal arrived 7 days late"},
                {"样机联调完成", "Prototype Integration Done", "李工", "Li", "", ""},
                {"客户验收", "Customer Acceptance", "张工", "Zhang", "", ""},
                {"回款", "Payment", "", "", "验收后 15 天", "15 days after acceptance"}
        };
        for (String[] f : msFixes) {
            n += jdbc.update("UPDATE milestones SET name = ?, owner = ?, notes = ? WHERE project_id = ? AND name = ?",
                    f[1], f[3], f[5], pid, f[0]);
        }

        String[][] bomFixes = {
                {"主控 MCU", "Main MCU", "立创商城", "LCSC"},
                {"半桥驱动", "Half-bridge Driver", "立创商城", "LCSC"},
                {"功率 MOSFET", "Power MOSFET", "立创商城", "LCSC"},
                {"控制箱体", "Control Enclosure", "宏达钣金", "Hongda Sheet Metal"},
                {"导线", "Wire", "五金机电城", "Hardware Market"},
                {"PCB 打样", "PCB Prototype", "嘉立创", "JLCPCB"}
        };
        for (String[] f : bomFixes) {
            n += jdbc.update("UPDATE bom_items SET name = ?, supplier = ? WHERE project_id = ? AND name = ?",
                    f[1], f[3], pid, f[0]);
        }

        String[][] bomSpecFixes = {
                {"300x400x150 冷轧板喷塑", "300x400x150 cold-rolled steel, powder coated", "本地钣金", "Local Sheet Metal"},
                {"RV 1.5mm² 蓝", "RV 1.5mm² blue", "起帆", "Qifan"},
                {"4 层 100x80mm 沉金 5pcs", "4-layer 100x80mm ENIG, 5pcs", "嘉立创", "JLCPCB"}
        };
        for (String[] f : bomSpecFixes) {
            n += jdbc.update("UPDATE bom_items SET spec = ?, brand = ? WHERE project_id = ? AND spec = ?",
                    f[1], f[3], pid, f[0]);
        }

        if (n > 0) {
            log.info("demo migration: {} rows of the seeded demo project translated to English", n);
        }
    }

    /**
     * Rewrites activity-log action labels written in Chinese by pre-1.2.0 releases.
     *
     * <p>The log stores a stable label that the frontend renders through the dictionary
     * ({@code tAct}); Chinese labels left in old rows would survive a language switch, so they
     * are normalised here. Idempotent.
     */
    private void translateLegacyActivity() {
        String[][] map = {
                {"登录", "Sign in"},
                {"修改口令", "Change Password"},
                {"修改设置", "Change Settings"},
                {"新建项目", "New Project"},
                {"更新项目", "Update Project"},
                {"删除项目", "Delete Project"},
                {"归档项目", "Archive Project"},
                {"取消归档", "Unarchive"},
                {"新建任务", "New Task"},
                {"更新任务", "Update Task"},
                {"删除任务", "Delete Task"},
                {"批量更新任务", "Bulk Update Tasks"},
                {"新建节点", "New Milestone"},
                {"更新节点", "Update Milestone"},
                {"删除节点", "Delete Milestone"},
                {"新增物料", "Add Item"},
                {"更新物料", "Update Item"},
                {"删除物料", "Delete Item"},
                {"批量更新物料", "Bulk Update Items"},
                {"导入物料", "Import Items"},
                {"新增用户", "Add User"},
                {"更新用户", "Update User"},
                {"删除用户", "Delete User"}
        };
        int n = 0;
        for (String[] m : map) {
            try {
                n += jdbc.update("UPDATE activity SET action = ? WHERE action = ?", m[1], m[0]);
            } catch (Exception ignore) {
                // activity table missing
            }
        }
        try {
            n += jdbc.update("UPDATE activity SET detail = REPLACE(detail, '共 ', '') WHERE detail LIKE '共 % 条'");
            n += jdbc.update("UPDATE activity SET detail = REPLACE(detail, ' 条', ' rows') WHERE detail LIKE '% 条'");
        } catch (Exception ignore) {
            // no legacy detail text
        }
        if (n > 0) {
            log.info("activity migration: {} rows translated to English", n);
        }
    }

    /**
     * Caps hours that contradict the elapsed window (for example 30 h inside a single day).
     *
     * <p>Both windows are checked: the actual one ({@code act_start}..{@code done_at} against
     * {@code act_hours}) and the planned one ({@code plan_start}..{@code plan_end} against
     * {@code est_hours}). The UI has always flagged these rows; they are corrected here once so the
     * table shows honest numbers. Only rows where both dates exist and the hours exceed
     * {@code days × 24} are touched, and the new value is written to the log. Idempotent.
     */
    private void clampActualHours() {
        clampWindow("act_start", "done_at", "act_hours", "actual");
        clampWindow("plan_start", "plan_end", "est_hours", "planned");
    }

    private void clampWindow(String startCol, String endCol, String hoursCol, String label) {
        List<Map<String, Object>> rows;
        try {
            rows = jdbc.queryForList("SELECT id, " + startCol + ", " + endCol + ", " + hoursCol + " FROM tasks"
                    + " WHERE COALESCE(" + startCol + ", '') <> '' AND COALESCE(" + endCol + ", '') <> ''"
                    + " AND " + hoursCol + " > 0");
        } catch (Exception ignore) {
            return;
        }
        int n = 0;
        for (Map<String, Object> r : rows) {
            LocalDate a = Values.date(r.get(startCol));
            LocalDate b = Values.date(r.get(endCol));
            if (a == null || b == null || a.isAfter(b)) {
                continue;
            }
            long days = ChronoUnit.DAYS.between(a, b) + 1;
            double cap = days * 24.0;
            double h = Values.dbl(r.get(hoursCol), 0);
            if (h > cap) {
                n += jdbc.update("UPDATE tasks SET " + hoursCol + " = ? WHERE id = ?", cap, r.get("id"));
                log.info("hours migration: task {} {} hours capped from {} h to {} h ({} day(s))",
                        r.get("id"), label, h, cap, days);
            }
        }
        if (n > 0) {
            log.info("hours migration: {} task(s) had {} hours beyond the elapsed window", n, label);
        }
    }

    /**
     * Keeps the archive flag and the status column consistent.
     *
     * <p>Before 1.2.4, archiving only set {@code archived = 1} and left the status untouched, while
     * the status filter offers {@code Archived}: rows archived that way never matched that filter.
     * Archived rows get the status and keep the old one in {@code prev_status}; rows that carry the
     * status without the flag are restored. Idempotent.
     */
    private void syncArchivedStatus() {
        try {
            int archived = jdbc.update("UPDATE projects SET prev_status = status, status = 'Archived'"
                    + " WHERE archived = 1 AND status <> 'Archived'");
            if (archived > 0) {
                log.info("archive migration: {} archived project(s) moved to the Archived status", archived);
            }
            int restored = jdbc.update("UPDATE projects SET status = COALESCE(NULLIF(prev_status, ''), 'In Progress'),"
                    + " prev_status = '' WHERE archived = 0 AND status = 'Archived'");
            if (restored > 0) {
                log.info("archive migration: {} project(s) restored from the Archived status", restored);
            }
        } catch (Exception ignore) {
            // legacy schema without prev_status
        }
    }

    private void seedDemo() {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("code", "DEMO-001");
        p.put("name", "Smart Distribution Box Controller");
        p.put("customer", "Demo Customer");
        p.put("owner", "Zhang");
        p.put("status", "In Progress");
        p.put("priority", "High");
        p.put("start_date", "2026-11-01");
        p.put("end_date", "2026-12-31");
        p.put("act_start", "2026-11-01");
        p.put("budget", 50000.0);
        p.put("labor_rate", 120.0);
        p.put("quote_price", 78000.0);
        p.put("description", "Demo project for task and BOM cost reporting; safe to delete.");
        long pid = projects.insert(p);

        Object[][] ts = {
                {"Requirements", "Customer Requirements & Specification", "Zhang", "Done", "High", "2026-11-01", "2026-11-05", "2026-11-01", "2026-11-05", 8.0, 10.0, 100},
                {"Design", "Electrical Schematic Design", "Li", "Done", "High", "2026-11-05", "2026-11-15", "2026-11-05", "2026-11-16", 24.0, 30.0, 100},
                {"Procurement", "MCU & Driver Sourcing", "Wang", "In Progress", "High", "2026-11-15", "2026-12-10", "2026-11-16", "", 6.0, 4.0, 60},
                {"Assembly", "Prototype Assembly", "Zhao", "To Do", "Medium", "2026-12-10", "2026-12-20", "", "", 16.0, 0.0, 0},
                {"Commissioning", "Integration & Burn-in Test", "Li", "To Do", "Medium", "2026-12-20", "2026-12-28", "", "", 24.0, 0.0, 0},
        };
        for (int i = 0; i < ts.length; i++) {
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("phase", ts[i][0]);
            t.put("name", ts[i][1]);
            t.put("assignee", ts[i][2]);
            t.put("status", ts[i][3]);
            t.put("priority", ts[i][4]);
            t.put("plan_start", ts[i][5]);
            t.put("plan_end", ts[i][6]);
            t.put("act_start", ts[i][7]);
            t.put("done_at", ts[i][8]);
            t.put("est_hours", ts[i][9]);
            t.put("act_hours", ts[i][10]);
            t.put("progress", ts[i][11]);
            t.put("sort_order", i);
            tasks.insert(pid, t);
        }

        Object[][] ms = {
                {"Design Review Passed", "Design Review", "2026-11-16", "2026-11-16", "Achieved", "Zhang", "Schematic & BOM Frozen"},
                {"Enclosure & PCB Arrival", "Arrival", "2026-12-05", "2026-12-12", "Delayed", "Wang", "Sheet metal arrived 7 days late"},
                {"Prototype Integration Done", "Integration", "2026-12-25", "", "In Progress", "Li", ""},
                {"Customer Acceptance", "Acceptance", "2026-12-30", "", "Not Started", "Zhang", ""},
                {"Payment", "Payment", "2027-01-15", "", "Not Started", "", "15 days after acceptance"},
        };
        for (int i = 0; i < ms.length; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", ms[i][0]);
            m.put("kind", ms[i][1]);
            m.put("plan_date", ms[i][2]);
            m.put("actual_date", ms[i][3]);
            m.put("status", ms[i][4]);
            m.put("owner", ms[i][5]);
            m.put("notes", ms[i][6]);
            m.put("sort_order", i);
            milestones.insert(pid, m);
        }

        Object[][] items = {
                {"MCU-STM32F407", "Main MCU", "STM32F407VGT6 LQFP100", "Electronics", "ST", 2.0, "pcs", 42.5, "LCSC", "Received", 7},
                {"DRV-IR2136", "Half-bridge Driver", "IR2136S SOIC-28", "Electronics", "Infineon", 4.0, "pcs", 18.0, "LCSC", "Received", 7},
                {"MOS-IRF3205", "Power MOSFET", "IRF3205 TO-220", "Electronics", "IR", 12.0, "pcs", 3.2, "LCSC", "Ordered", 5},
                {"CASE-300", "Control Enclosure", "300x400x150 cold-rolled steel, powder coated", "Mechanical", "Local Sheet Metal", 1.0, "set", 380.0, "Hongda Sheet Metal", "Quoted", 15},
                {"WIRE-1.5", "Wire", "RV 1.5mm² blue", "Cables", "Qifan", 100.0, "m", 1.35, "Hardware Market", "To Quote", 3},
                {"PCB-4L", "PCB Prototype", "4-layer 100x80mm ENIG, 5pcs", "Outsourced", "JLCPCB", 1.0, "lot", 260.0, "JLCPCB", "Ordered", 6},
        };
        for (int i = 0; i < items.length; i++) {
            Map<String, Object> it = new LinkedHashMap<>();
            it.put("code", items[i][0]);
            it.put("name", items[i][1]);
            it.put("spec", items[i][2]);
            it.put("category", items[i][3]);
            it.put("brand", items[i][4]);
            it.put("qty", items[i][5]);
            it.put("unit", items[i][6]);
            it.put("unit_price", items[i][7]);
            it.put("supplier", items[i][8]);
            it.put("purchase_status", items[i][9]);
            it.put("lead_days", items[i][10]);
            it.put("sort_order", i);
            bom.insert(pid, it);
        }
    }
}
