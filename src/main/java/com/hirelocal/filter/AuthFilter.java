package com.hirelocal.filter;

import jakarta.servlet.*;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.*;
import java.io.IOException;

/**
 * Protects /customer/*, /worker/* and /admin/*:
 *  - must be logged in
 *  - must have the right role for that folder (a customer can't open /worker/ or /admin/ pages)
 *  - pages are sent with no-store so the browser never shows an old copy after logout / re-login
 */
@WebFilter(urlPatterns = {"/customer/*", "/worker/*", "/admin/*"})
public class AuthFilter implements Filter {

    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String base = request.getContextPath();

        response.setHeader("Cache-Control", "no-store, no-cache, must-revalidate");
        response.setHeader("Pragma", "no-cache");
        response.setDateHeader("Expires", 0);

        HttpSession session = request.getSession(false);
        boolean loggedIn = (session != null && session.getAttribute("userId") != null);
        if (!loggedIn) {
            response.sendRedirect(base + "/login.html");
            return;
        }

        String path = request.getServletPath();

        // shared static files (e.g. customer/assets/js/api.js is also used by worker pages)
        if (path.contains("/assets/")) {
            chain.doFilter(req, res);
            return;
        }

        String role = (String) session.getAttribute("userRole");
        String needed = path.startsWith("/customer/") ? "CUSTOMER"
                      : path.startsWith("/worker/") ? "WORKER"
                      : "ADMIN";

        boolean allowed = needed.equals(role) || ("ADMIN".equals(needed) && "SUPER_ADMIN".equals(role));
        if (!allowed) {
            // send the user to the dashboard that belongs to them
            String home = "CUSTOMER".equals(role) ? "/customer/dashboard.html"
                        : "WORKER".equals(role) ? "/worker/dashboard.html"
                        : "/admin/dashboard.html";
            response.sendRedirect(base + home);
            return;
        }

        chain.doFilter(req, res);
    }
}