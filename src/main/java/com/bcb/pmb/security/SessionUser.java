package com.bcb.pmb.security;

/** Signed-in user held in the session. */
public record SessionUser(long id, String username, String displayName, String role, boolean mustChange) {

    public static final String ATTR = "pmb.user";

    public boolean isAdmin() {
        return "admin".equals(role);
    }

    public boolean isViewer() {
        return "viewer".equals(role);
    }
}
