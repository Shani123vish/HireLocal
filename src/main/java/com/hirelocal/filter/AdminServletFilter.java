package com.hirelocal.filter;

import com.hirelocal.util.Auth;
import jakarta.servlet.*;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.*;
import java.io.IOException;

/** Only a logged-in admin can call these servlets. */
@WebFilter(urlPatterns = {"/AdminDashboardServlet", "/VerifyWorkerServlet", "/PendingWorkersServlet"})
public class AdminServletFilter implements Filter {

    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {

        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;

        if (!Auth.isAdmin(request)) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN);
            return;
        }
        chain.doFilter(req, res);
    }
}