package com.hirelocal.util;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/** Small helpers so every servlet reads the session the same way. */
public final class Auth {

    private Auth() {}

    /** Logged-in user id, or null. */
    public static Integer userId(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        if (s == null) return null;
        Object o = s.getAttribute("userId");
        return (o instanceof Integer) ? (Integer) o : null;
    }

    public static String role(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        return s == null ? null : (String) s.getAttribute("userRole");
    }

    public static boolean isAdmin(HttpServletRequest req) {
        String r = role(req);
        return "ADMIN".equals(r) || "SUPER_ADMIN".equals(r);
    }
}