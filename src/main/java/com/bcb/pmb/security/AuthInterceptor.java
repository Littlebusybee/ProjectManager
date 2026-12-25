package com.bcb.pmb.security;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.Values;
import com.bcb.pmb.repo.SystemRepo;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.net.URI;
import java.util.Map;

/**
 * Central authentication and authorization (enforced server-side, not by hiding buttons):
 *  - Session check: the user row is re-read on every request, so deletion or demotion applies at once
 *  - Roles: admin (full access) / editor (can write) / viewer (read-only)
 *  - Admin only: user management, settings writes, database backup
 *  - Origin check on writes, together with SameSite=Lax, blocks CSRF
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private final SystemRepo repo;

    public AuthInterceptor(SystemRepo repo) {
        this.repo = repo;
    }

    public static SessionUser user(HttpServletRequest req) {
        Object v = req.getAttribute(SessionUser.ATTR);
        if (v instanceof SessionUser su) {
            return su;
        }
        throw new ApiException("error.not_signed_in", 401);
    }

    public static SessionUser maybeUser(HttpServletRequest req) {
        Object v = req.getAttribute(SessionUser.ATTR);
        return v instanceof SessionUser su ? su : null;
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse resp, Object handler) {
        String path = req.getRequestURI();
        if (!path.startsWith("/api/")) {
            return true;
        }
        String method = req.getMethod();
        if ("OPTIONS".equals(method)) {
            return true;
        }

        SessionUser user = resolve(req);
        req.setAttribute(SessionUser.ATTR, user);

        boolean isPublic = path.equals("/api/auth/login") || path.equals("/api/auth/me")
                || path.equals("/api/auth/logout") || path.equals("/api/auth/version");
        if (isPublic) {
            return true;
        }

        if (user == null) {
            if (repo.getBool("auth_disabled", false)) {
                user = new SessionUser(0L, "anonymous", "Guest", "admin", false);
                req.setAttribute(SessionUser.ATTR, user);
            } else {
                throw new ApiException("error.not_signed_in", 401);
            }
        }

        // Personal account endpoints stay usable for every role (a read-only user still owns the password)
        boolean personal = path.equals("/api/auth/password") || path.equals("/api/auth/lang");
        // Until the bootstrap password is changed only these endpoints answer, so admin123 cannot be used to read data
        if (user.mustChange() && !personal && !path.equals("/api/dict")) {
            throw new ApiException("error.must_change", 403);
        }

        boolean write = !"GET".equals(method) && !"HEAD".equals(method);
        if (write && user.isViewer() && !personal) {
            throw new ApiException("error.readonly", 403);
        }
        boolean adminOnly = path.startsWith("/api/users") || path.startsWith("/api/backup")
                || (path.equals("/api/settings") && write) || path.equals("/api/settings/test")
                || (path.equals("/api/dict") && write) || (path.startsWith("/api/update") && write);
        if (adminOnly && !user.isAdmin()) {
            throw new ApiException("error.admin_only", 403);
        }
        if (write) {
            checkOrigin(req);
        }
        return true;
    }

    private SessionUser resolve(HttpServletRequest req) {
        HttpSession session = req.getSession(false);
        if (session == null) {
            return null;
        }
        Object uid = session.getAttribute("uid");
        if (!(uid instanceof Long id)) {
            return null;
        }
        Map<String, Object> row = repo.findById(id);
        if (row == null) {
            session.invalidate();
            return null;
        }
        return new SessionUser(id, Values.str(row.get("username")),
                Values.str(row.get("display_name")), Values.str(row.get("role"), "viewer"),
                Values.i(row.get("must_change"), 0) == 1);
    }

    private void checkOrigin(HttpServletRequest req) {
        String origin = req.getHeader("Origin");
        if (origin == null || origin.isEmpty() || "null".equals(origin)) {
            return;
        }
        try {
            String originHost = URI.create(origin).getAuthority();
            String host = req.getHeader("Host");
            if (originHost != null && host != null && !originHost.equalsIgnoreCase(host)) {
                throw new ApiException("error.csrf", 403);
            }
        } catch (IllegalArgumentException e) {
            throw new ApiException("error.bad_origin", 403);
        }
    }
}
