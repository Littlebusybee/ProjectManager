package com.bcb.pmb.web;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.PasswordService;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.SystemRepo;
import com.bcb.pmb.security.AuthInterceptor;
import com.bcb.pmb.security.LoginGuard;
import com.bcb.pmb.security.SessionUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.InetAddress;
import java.util.LinkedHashMap;
import java.util.Map;

/** Sign in, sign out, current identity, password change. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final SystemRepo repo;
    private final PasswordService passwords;
    private final LoginGuard guard;

    /** Build version, so a page can tell that a restart brought a new build. */
    @org.springframework.beans.factory.annotation.Value("${pmb.version:dev}")
    private String appVersion;

    public AuthController(SystemRepo repo, PasswordService passwords, LoginGuard guard) {
        this.repo = repo;
        this.passwords = passwords;
        this.guard = guard;
    }

    /** Public on purpose: after an update the session is gone, but the page still needs this. */
    @GetMapping("/version")
    public Map<String, Object> version() {
        return Map.of("version", appVersion);
    }

    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        String ip = clientIp(req);
        if (guard.blocked(ip)) {
            throw new ApiException("error.too_many_logins", 429);
        }
        String username = Values.str(body.get("username")).trim();
        String password = body.get("password") == null ? "" : String.valueOf(body.get("password"));
        Map<String, Object> row = repo.findByUsername(username);
        if (row == null || !passwords.matches(password, Values.str(row.get("pwd_hash")))) {
            guard.fail(ip);
            throw new ApiException("error.bad_credentials", 401);
        }
        guard.ok(ip);

        HttpSession session = req.getSession(true);
        req.changeSessionId();
        long uid = Values.lng(row.get("id"));
        session.setAttribute("uid", uid);
        repo.log(username, "Sign in", "user", uid, "IP " + ip);
        repo.touchLogin(uid);

        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> pub = publicUser(new SessionUser(uid, username, Values.str(row.get("display_name")),
                Values.str(row.get("role"), "viewer"), Values.i(row.get("must_change"), 0) == 1));
        pub.put("lang", Values.str(row.get("lang"), ""));
        out.put("user", pub);
        return out;
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return Map.of("ok", true);
    }

    @GetMapping("/me")
    public Map<String, Object> me(HttpServletRequest req) {
        SessionUser u = AuthInterceptor.maybeUser(req);
        boolean disabled = repo.getBool("auth_disabled", false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("title", repo.get("domain_title", "Project & BOM Manager"));
        out.put("auth_disabled", disabled);
        if (u == null && disabled) {
            u = new SessionUser(0L, "anonymous", "Guest", "admin", false);
        }
        if (u == null) {
            out.put("user", null);
        } else {
            Map<String, Object> pub = publicUser(u);
            Map<String, Object> row = repo.findById(u.id());
            pub.put("lang", row == null ? "" : Values.str(row.get("lang"), ""));
            out.put("user", pub);
        }
        return out;
    }

    /** Remember the interface language of the signed-in user (guests keep it in localStorage). */
    @PostMapping("/lang")
    public Map<String, Object> setLang(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        SessionUser u = AuthInterceptor.user(req);
        String lang = "zh".equalsIgnoreCase(Values.str(body.get("lang"))) ? "zh" : "en";
        repo.setUserLang(u.id(), lang);
        return Map.of("lang", lang);
    }

    @PostMapping("/password")
    public Map<String, Object> changePassword(@RequestBody Map<String, Object> body, HttpServletRequest req) {
        SessionUser u = AuthInterceptor.user(req);
        String oldPwd = body.get("old_password") == null ? "" : String.valueOf(body.get("old_password"));
        String newPwd = body.get("new_password") == null ? "" : String.valueOf(body.get("new_password"));
        if (newPwd.length() < 8) {
            throw new ApiException("error.password_too_short");
        }
        Map<String, Object> row = repo.findById(u.id());
        if (row == null || !passwords.matches(oldPwd, Values.str(row.get("pwd_hash")))) {
            throw new ApiException("error.wrong_old_password");
        }
        // Re-typing the same secret is almost always a slip and leaves the account as it was
        if (newPwd.equals(oldPwd)) {
            throw new ApiException("error.same_password");
        }
        repo.updatePassword(u.id(), passwords.hash(newPwd), false);
        repo.log(u.username(), "Change Password", "user", u.id(), null);
        return Map.of("ok", true);
    }

    public static Map<String, Object> publicUser(SessionUser u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id());
        m.put("username", u.username());
        m.put("display_name", u.displayName() == null || u.displayName().isEmpty() ? u.username() : u.displayName());
        m.put("role", u.role());
        m.put("must_change", u.mustChange());
        return m;
    }

    /** Client IP: prefer X-Forwarded-For behind a reverse proxy (only from loopback). */
    private String clientIp(HttpServletRequest req) {
        String remote = req.getRemoteAddr();
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isEmpty() && isLoopback(remote)) {
            int comma = xff.indexOf(',');
            return (comma > 0 ? xff.substring(0, comma) : xff).trim();
        }
        return remote;
    }

    private boolean isLoopback(String ip) {
        try {
            return InetAddress.getByName(ip).isLoopbackAddress();
        } catch (Exception e) {
            return false;
        }
    }
}
