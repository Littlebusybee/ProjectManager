package com.bcb.pmb.update;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.repo.SystemRepo;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Version checking and in-place updates.
 *
 * <p>This build knows exactly one release host — the one it was published on — and never asks
 * any other site for a version. The running build compares itself with the newest release
 * there; when that release ships a {@code .jar} asset the update is applied without any
 * manual step: the jar is downloaded next to the data directory, checked, and a helper
 * script swaps it while the service restarts. The script keeps the previous jar and rolls
 * back when the new build does not answer, so a broken download can never leave the site offline.
 *
 * <p>Anything the application does not know about itself (task name, jar path, writability)
 * is discovered at runtime and reported to the UI, which shows the exact reason when an
 * automatic update is not possible on this host.
 */
@Service
public class UpdateService {

    private static final Logger log = LoggerFactory.getLogger(UpdateService.class);

    private static final long CHECK_TTL_MS = 10 * 60 * 1000L;
    private static final Pattern SHA256 = Pattern.compile("\\b([0-9a-fA-F]{64})\\b");

    /*
     * The release line of this build. A build published on one host updates itself from that
     * host and from nowhere else, so these four values are the whole difference between the
     * lines: label for the UI, repository, release API and release page.
     */
    private static final String LINE_LABEL = "GitHub";
    private static final String LINE_REPO = "Littlebusybee/ProjectManager";
    private static final String LINE_API = "https://api.github.com/repos/%s/releases/latest";
    private static final String LINE_PAGE = "https://github.com/%s/releases/tag/%s";

    private final SystemRepo repo;
    private final ApplicationContext context;
    private final ObjectMapper om = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "pmb-update");
        t.setDaemon(true);
        return t;
    });
    private final AtomicReference<String> state = new AtomicReference<>("idle");
    private final AtomicBoolean busy = new AtomicBoolean(false);

    @Value("${pmb.version:dev}")
    private String appVersion;

    @Value("${pmb.data-dir:./data}")
    private String dataDir;

    /** Shown in the UI next to the newest release; also the value the API reports. */
    @Value("${pmb.update.host:" + LINE_LABEL + "}")
    private String hostLabel;

    @Value("${pmb.update.repo:" + LINE_REPO + "}")
    private String repoName;

    /** %s is replaced by the repository; point it at a mirror or a local test server. */
    @Value("${pmb.update.api:" + LINE_API + "}")
    private String releaseApi;

    /**
     * Release page of a tag. {@code tag} or {@code version} markers select the right part;
     * a template without markers is used as the page itself.
     */
    @Value("${pmb.update.page:" + LINE_PAGE + "}")
    private String releasePage;

    @Value("${pmb.update.enabled:true}")
    private boolean enabled;

    /** auto | task | process | unsupported · overrides what is detected, for unusual installs. */
    @Value("${pmb.update.mode:auto}")
    private String modeOverride;

    @Value("${server.port:8080}")
    private String serverPort;

    private volatile ReleaseInfo latest;
    private volatile long checkedAt;
    private volatile String checkError = "";
    private volatile long bytesDone;
    private volatile long bytesTotal;
    private volatile String progressMessage = "";
    private volatile String taskCache;
    private volatile long taskCacheAt;

    public UpdateService(SystemRepo repo, ApplicationContext context) {
        this.repo = repo;
        this.context = context;
    }

    @PostConstruct
    void scheduleChecks() {
        scheduler.scheduleWithFixedDelay(() -> {
            try {
                if (!enabled) {
                    return;
                }
                if (System.currentTimeMillis() - checkedAt < CHECK_TTL_MS) {
                    return;
                }
                check(false);
            } catch (RuntimeException e) {
                log.debug("scheduled update check failed", e);
            }
        }, 25, 3600, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        scheduler.shutdownNow();
    }

    // ------------------------------------------------ public API

    /** Everything the UI needs: current version, last check result, this host's update capability. */
    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("current", appVersion);
        m.put("host", hostLabel);
        m.put("enabled", enabled);
        m.put("checked_at", checkedAt == 0 ? "" : Instant.ofEpochMilli(checkedAt).toString());
        m.put("update_available", updateAvailable());
        m.put("latest", latest == null ? null : latest.toMap());
        m.put("runtime", runtime());
        m.put("progress", progress());
        m.put("last_result", lastResult());
        m.put("error", checkError);
        return m;
    }

    /** Ask the release host of this build; results are cached for ten minutes unless forced. */
    public Map<String, Object> check(boolean force) {
        synchronized (this) {
            if (!enabled) {
                checkError = "disabled";
                return status();
            }
            if (!force && latest != null && System.currentTimeMillis() - checkedAt < CHECK_TTL_MS) {
                return status();
            }
            try {
                ReleaseInfo r = fetch();
                if (r != null) {
                    latest = r;
                    checkedAt = System.currentTimeMillis();
                    checkError = "";
                    log.info("newest release is {}", r.version());
                }
            } catch (IOException | InterruptedException | RuntimeException e) {
                if (e instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                }
                checkError = e.getMessage() == null ? e.toString() : e.getMessage();
                log.info("update check failed: {}", checkError);
            }
            return status();
        }
    }

    /** Download the newest build in the background; the process exits by itself once the swap starts. */
    public Map<String, Object> apply(String username) {
        if (!enabled) {
            throw new ApiException("error.update_disabled");
        }
        ReleaseInfo r = latest;
        if (r == null || compareVersions(r.version(), appVersion) <= 0) {
            throw new ApiException("error.update_not_available");
        }
        if ("unsupported".equals(runtime().get("mode"))) {
            throw new ApiException("error.update_unsupported");
        }
        if (!"jar".equals(r.kind())) {
            throw new ApiException("error.update_no_jar");
        }
        if (!busy.compareAndSet(false, true)) {
            throw new ApiException("error.update_busy");
        }
        bytesDone = 0;
        bytesTotal = r.assetSize();
        progressMessage = r.assetName();
        state.set("downloading");
        repo.log(username, "Update System", "settings", null, "-> v" + r.version());
        scheduler.submit(() -> runUpdate(r));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("version", r.version());
        out.put("state", state.get());
        return out;
    }

    // ------------------------------------------------ the update itself

    private void runUpdate(ReleaseInfo r) {
        try {
            Path dir = updateDir();
            Files.createDirectories(dir);
            Path jar = currentJar();
            if (jar == null) {
                throw new IOException("pmb.jar could not be located from the running process");
            }
            Path staged = dir.resolve("pmb-" + r.version() + ".jar");
            download(r.assetUrl(), staged, r.assetSize());

            state.set("verifying");
            progressMessage = "";
            verifyJar(staged);
            verifyChecksum(r, staged);

            state.set("installing");
            Path script = dir.resolve("apply-update.ps1");
            writeScript(script);
            writeRelaunch(dir);
            startScript(script, jar, staged, r.version());

            state.set("restarting");
            Thread.sleep(1500);
            log.info("restarting to apply version {}", r.version());
            int code = SpringApplication.exit(context, () -> 0);
            System.exit(code);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            fail(e);
        } catch (IOException | RuntimeException e) {
            fail(e);
        }
    }

    private void fail(Exception e) {
        log.error("update failed", e);
        state.set("failed");
        progressMessage = e.getMessage() == null ? e.toString() : e.getMessage();
        busy.set(false);
    }

    private void download(String url, Path target, long expected) throws IOException, InterruptedException {
        Path part = target.resolveSibling(target.getFileName() + ".part");
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", "ProjectManager/" + appVersion)
                .GET()
                .build();
        HttpResponse<InputStream> res = http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (res.statusCode() != 200) {
            throw new IOException("download failed: HTTP " + res.statusCode());
        }
        long total = res.headers().firstValueAsLong("Content-Length").orElse(0);
        if (total <= 0) {
            total = expected;
        }
        bytesTotal = total;
        bytesDone = 0;
        try (InputStream in = res.body(); OutputStream out = Files.newOutputStream(part)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                bytesDone += n;
            }
        }
        long size = Files.size(part);
        if (expected > 0 && size != expected) {
            Files.deleteIfExists(part);
            throw new IOException("download incomplete: expected " + expected + " bytes, got " + size);
        }
        Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
    }

    /** A jar that is not a Spring Boot build would never start, so it is rejected before the swap. */
    private void verifyJar(Path jar) throws IOException {
        try (JarFile jf = new JarFile(jar.toFile())) {
            String main = jf.getManifest() == null
                    ? null : jf.getManifest().getMainAttributes().getValue("Main-Class");
            if (main == null || !main.startsWith("org.springframework.boot.loader")) {
                throw new IOException("the downloaded file is not a ProjectManager build");
            }
        }
    }

    private void verifyChecksum(ReleaseInfo r, Path jar) throws IOException, InterruptedException {
        if (r.sha256Url() == null || r.sha256Url().isEmpty()) {
            return;
        }
        HttpResponse<String> res = send(r.sha256Url(), Duration.ofSeconds(20));
        if (res.statusCode() != 200) {
            return;
        }
        Matcher m = SHA256.matcher(res.body());
        if (!m.find()) {
            return;
        }
        String want = m.group(1).toLowerCase(Locale.ROOT);
        String got = sha256(jar);
        if (!want.equals(got)) {
            throw new IOException("checksum mismatch: release says " + want + ", download is " + got);
        }
    }

    private void writeScript(Path target) throws IOException {
        try (InputStream in = UpdateService.class.getResourceAsStream("/deploy/apply-update.ps1")) {
            if (in == null) {
                throw new IOException("apply-update.ps1 is missing from this build");
            }
            Files.write(target, in.readAllBytes());
        }
    }

    /**
     * Record the command line of this process, so a hand-started instance keeps its own
     * -D options (port, data dir, profile, mirror URLs) across the restart.
     */
    private void writeRelaunch(Path dir) throws IOException {
        Path jar = currentJar();
        if (jar == null) {
            return;
        }
        List<String> args = new ArrayList<>(ManagementFactory.getRuntimeMXBean().getInputArguments());
        args.add("-jar");
        args.add(jar.toString());
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("java", Paths.get(System.getProperty("java.home", ""), "bin", "java.exe").toString());
        spec.put("cwd", System.getProperty("user.dir", "."));
        spec.put("args", args);
        Files.writeString(dir.resolve("relaunch.json"), om.writeValueAsString(spec), StandardCharsets.UTF_8);
    }

    private void startScript(Path script, Path jar, Path staged, String version) throws IOException {
        Path ps = Paths.get(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"),
                "System32", "WindowsPowerShell", "v1.0", "powershell.exe");
        String exe = Files.isRegularFile(ps) ? ps.toString() : "powershell.exe";
        Path javaExe = Paths.get(System.getProperty("java.home", ""), "bin", "java.exe");
        String workDir = System.getProperty("user.dir", ".");
        Map<String, Object> rt = runtime();
        String mode = String.valueOf(rt.get("mode"));
        String taskName = "task".equals(mode) ? String.valueOf(rt.get("task")) : "";
        List<String> cmd = new ArrayList<>(List.of(exe,
                "-NoProfile", "-ExecutionPolicy", "Bypass", "-WindowStyle", "Hidden",
                "-File", script.toString(),
                "-OldPid", String.valueOf(ProcessHandle.current().pid()),
                "-JarPath", jar.toString(),
                "-StagedJar", staged.toString(),
                "-TargetVersion", version,
                "-TaskName", taskName,
                "-JavaExe", Files.isRegularFile(javaExe) ? javaExe.toString() : "",
                "-WorkDir", workDir,
                "-DataDir", dataRoot().toString(),
                "-Port", serverPort,
                "-Mode", mode));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(new File(workDir));
        pb.redirectErrorStream(true);
        Path logFile = updateDir().resolve("launcher.log");
        pb.redirectOutput(ProcessBuilder.Redirect.appendTo(logFile.toFile()));
        Process p = pb.start();
        log.info("update script launched with pid {}", p.pid());
    }

    // ------------------------------------------------ runtime discovery

    /**
     * What this host can do: a scheduled task (the installer and the script both register one),
     * a plain java process, or nothing automatic at all (Docker / Linux: manual update).
     */
    private Map<String, Object> runtime() {
        Map<String, Object> m = new LinkedHashMap<>();
        Path jar = currentJar();
        String task = detectTask();
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        String mode;
        if (!windows || jar == null) {
            mode = "unsupported";
        } else if (!"auto".equals(modeOverride)) {
            mode = List.of("task", "process").contains(modeOverride) ? modeOverride : "unsupported";
        } else if (!task.isEmpty()) {
            mode = "task";
        } else {
            mode = "process";
        }
        m.put("mode", mode);
        m.put("os", System.getProperty("os.name", ""));
        m.put("jar", jar == null ? "" : jar.toString());
        m.put("task", "task".equals(mode) ? task : "");
        m.put("writable", jar != null && jar.getParent() != null && Files.isWritable(jar.getParent()));
        m.put("port", serverPort);
        return m;
    }

    /** The jar this process runs from; {@code -Dpmb.update.jar} or PMB_JAR_PATH overrides it. */
    private Path currentJar() {
        String forced = System.getProperty("pmb.update.jar", System.getenv("PMB_JAR_PATH"));
        if (forced != null && !forced.isBlank()) {
            return Paths.get(forced.trim()).toAbsolutePath().normalize();
        }
        String command = System.getProperty("sun.java.command", "");
        String first = command.trim();
        if (first.startsWith("\"")) {
            int end = first.indexOf('"', 1);
            if (end > 1) {
                first = first.substring(1, end);
            }
        } else {
            int space = first.indexOf(' ');
            if (space > 0) {
                first = first.substring(0, space);
            }
        }
        if (first.toLowerCase(Locale.ROOT).endsWith(".jar")) {
            return Paths.get(first).toAbsolutePath().normalize();
        }
        return null;
    }

    /** Task Scheduler entry that owns this process, discovered once a minute at most. */
    private String detectTask() {
        String forced = System.getProperty("pmb.update.task", System.getenv("PMB_TASK_NAME"));
        if (forced != null && !forced.isBlank()) {
            return forced.trim();
        }
        long now = System.currentTimeMillis();
        if (taskCache != null && now - taskCacheAt < 60_000L) {
            return taskCache;
        }
        String found = "";
        for (String name : List.of("ProjectManager", "PrjMngBOM")) {
            if (taskExists(name)) {
                found = name;
                break;
            }
        }
        taskCache = found;
        taskCacheAt = now;
        return found;
    }

    private boolean taskExists(String name) {
        try {
            Process p = new ProcessBuilder("schtasks.exe", "/query", "/tn", name)
                    .redirectErrorStream(true).start();
            p.getInputStream().readAllBytes();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // ------------------------------------------------ release lookup

    /** Replaces the first {@code %s} only, so a template with two of them can take two values. */
    private static String fillFirst(String template, String value) {
        int i = template.indexOf("%s");
        return i < 0 ? template : template.substring(0, i) + value + template.substring(i + 2);
    }

    private ReleaseInfo fetch() throws IOException, InterruptedException {
        String url = releaseApi.contains("%s") ? String.format(releaseApi, repoName) : releaseApi;
        HttpResponse<String> res = send(url, Duration.ofSeconds(12));
        if (res.statusCode() != 200) {
            throw new IOException("HTTP " + res.statusCode());
        }
        JsonNode root = om.readTree(stripBom(res.body()));
        String tag = root.path("tag_name").asText("");
        if (tag.isEmpty()) {
            throw new IOException("no release published");
        }
        String version = tag.replaceFirst("^[vV]", "");
        String notes = root.path("body").asText("");
        String published = root.path("published_at").asText(root.path("created_at").asText(""));
        /* the template may carry two %s: repository first, tag second */
        String page = fillFirst(fillFirst(releasePage, repoName), tag)
                .replace("{tag}", tag)
                .replace("{version}", version);

        String jarName = null;
        String jarUrl = null;
        String shaUrl = null;
        String exeName = null;
        String exeUrl = null;
        long jarSize = 0;
        long exeSize = 0;
        for (JsonNode a : root.path("assets")) {
            String name = a.path("name").asText("");
            String dl = a.path("browser_download_url").asText("");
            long size = a.path("size").asLong(0);
            if (name.isEmpty() || dl.isEmpty()) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.endsWith(".jar")) {
                if (lower.contains("sources") || lower.contains("javadoc")) {
                    continue;
                }
                if (jarUrl == null) {
                    jarName = name;
                    jarUrl = dl;
                    jarSize = size;
                }
            } else if (lower.endsWith(".sha256")) {
                if (lower.startsWith("pmb.jar") || lower.startsWith("projectmanager")) {
                    shaUrl = dl;
                } else if (shaUrl == null) {
                    shaUrl = dl;
                }
            } else if (lower.endsWith(".exe") && exeUrl == null) {
                exeName = name;
                exeUrl = dl;
                exeSize = size;
            }
        }
        if (jarUrl != null) {
            return new ReleaseInfo(hostLabel, version, tag, notes, published, "jar",
                    jarName, jarUrl, jarSize, shaUrl == null ? "" : shaUrl, page);
        }
        if (exeUrl != null) {
            return new ReleaseInfo(hostLabel, version, tag, notes, published, "installer",
                    exeName, exeUrl, exeSize, "", page);
        }
        return new ReleaseInfo(hostLabel, version, tag, notes, published, "none", "", "", 0, "", page);
    }

    private HttpResponse<String> send(String url, Duration timeout) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(timeout)
                .header("User-Agent", "ProjectManager/" + appVersion)
                .header("Accept", "application/json")
                .GET()
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    // ------------------------------------------------ helpers

    private boolean updateAvailable() {
        ReleaseInfo r = latest;
        return r != null && compareVersions(r.version(), appVersion) > 0;
    }

    private Map<String, Object> progress() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("state", state.get());
        m.put("done", bytesDone);
        m.put("total", bytesTotal);
        m.put("percent", bytesTotal > 0 ? (int) Math.min(100, bytesDone * 100 / bytesTotal) : 0);
        m.put("message", progressMessage);
        return m;
    }

    /** Outcome of the last swap, as written by the helper script. */
    @SuppressWarnings("unchecked")
    private Map<String, Object> lastResult() {
        Path f = updateDir().resolve("last-result.json");
        if (!Files.isRegularFile(f)) {
            return null;
        }
        try {
            Map<String, Object> m = om.readValue(stripBom(Files.readString(f, StandardCharsets.UTF_8)), Map.class);
            Object v = m.get("version");
            m.put("applied", v != null && String.valueOf(v).equals(appVersion));
            return m;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private Path dataRoot() {
        return Paths.get(dataDir).toAbsolutePath().normalize();
    }

    private Path updateDir() {
        return dataRoot().resolve("update");
    }

    private static String stripBom(String s) {
        return s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF' ? s.substring(1) : s;
    }

    static String sha256(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-256 is unavailable", e);
        }
    }

    /** Compare dotted versions: 1.2.10 is newer than 1.2.9, a trailing -rc is ignored. */
    static int compareVersions(String a, String b) {
        int[] x = parseVersion(a);
        int[] y = parseVersion(b);
        int len = Math.max(x.length, y.length);
        for (int i = 0; i < len; i++) {
            int xi = i < x.length ? x[i] : 0;
            int yi = i < y.length ? y[i] : 0;
            if (xi != yi) {
                return Integer.compare(xi, yi);
            }
        }
        return 0;
    }

    private static int[] parseVersion(String v) {
        String s = v == null ? "" : v.trim().replaceFirst("^[vV]", "");
        List<Integer> nums = new ArrayList<>();
        for (String part : s.split("[^0-9]+")) {
            if (part.isEmpty()) {
                continue;
            }
            try {
                nums.add(Integer.parseInt(part));
            } catch (NumberFormatException e) {
                break;
            }
            if (nums.size() == 4) {
                break;
            }
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = nums.get(i);
        }
        return out;
    }
}
