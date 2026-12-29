package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/**
 * Customer's saved workers.
 * POST toggle  workerId                      -> saves / removes
 * GET  list    [categoryId, cityId]          -> saved workers (with filters: only bookable ones in that category + city)
 */
@WebServlet("/FavoriteServlet")
public class FavoriteServlet extends HttpServlet {

    private static final Gson gson = new Gson();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handle(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        handle(req, resp);
    }

    private void handle(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");

        Integer me = Auth.userId(req);
        if (me == null || !"CUSTOMER".equals(Auth.role(req))) {
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            error(resp, "Only customers can save workers");
            return;
        }

        String action = req.getParameter("action");
        try {
            if ("toggle".equals(action) && "POST".equals(req.getMethod())) {
                toggle(req, resp, me);
            } else if ("list".equals(action)) {
                list(req, resp, me);
            } else {
                error(resp, "Invalid action");
            }
        } catch (Exception e) {
            e.printStackTrace();
            error(resp, "Something went wrong. Please try again.");
        }
    }

    private void toggle(HttpServletRequest req, HttpServletResponse resp, int me) throws Exception {
        Integer workerId = parseInt(req.getParameter("workerId"));
        if (workerId == null) { error(resp, "Invalid worker"); return; }

        try (Connection con = GigNestDB.getConnection()) {
            boolean exists;
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT 1 FROM favorites WHERE customer_id = ? AND worker_id = ?")) {
                ps.setInt(1, me);
                ps.setInt(2, workerId);
                try (ResultSet rs = ps.executeQuery()) { exists = rs.next(); }
            }

            if (exists) {
                try (PreparedStatement ps = con.prepareStatement(
                        "DELETE FROM favorites WHERE customer_id = ? AND worker_id = ?")) {
                    ps.setInt(1, me);
                    ps.setInt(2, workerId);
                    ps.executeUpdate();
                }
            } else {
                try (PreparedStatement chk = con.prepareStatement(
                        "SELECT 1 FROM users WHERE id = ? AND role = 'WORKER'")) {
                    chk.setInt(1, workerId);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (!rs.next()) { error(resp, "Worker not found"); return; }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO favorites (customer_id, worker_id) VALUES (?, ?)")) {
                    ps.setInt(1, me);
                    ps.setInt(2, workerId);
                    ps.executeUpdate();
                }
            }

            Map<String, Object> out = new HashMap<>();
            out.put("success", true);
            out.put("favorited", !exists);
            resp.getWriter().write(gson.toJson(out));
        }
    }

    private void list(HttpServletRequest req, HttpServletResponse resp, int me) throws Exception {
        Integer categoryId = parseInt(req.getParameter("categoryId"));
        Integer cityId = parseInt(req.getParameter("cityId"));
        boolean filtered = categoryId != null && cityId != null;

        String sql = "SELECT u.id, u.name, wp.rating, wp.base_price, wp.total_jobs, wp.is_available, "
                   + "sc.name AS categoryName, (fs.worker_id IS NOT NULL) AS isFeatured "
                   + "FROM favorites f "
                   + "JOIN users u ON u.id = f.worker_id "
                   + "JOIN worker_profiles wp ON wp.user_id = u.id "
                   + "JOIN service_categories sc ON sc.id = wp.skill_category_id "
                   + "LEFT JOIN (SELECT DISTINCT worker_id FROM worker_subscriptions WHERE expires_at > NOW()) fs "
                   + "       ON fs.worker_id = u.id "
                   + "WHERE f.customer_id = ? "
                   + (filtered ? "AND wp.skill_category_id = ? AND u.city_id = ? AND wp.is_verified = 1 AND wp.is_available = 1 " : "")
                   + "ORDER BY f.created_at DESC";

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = GigNestDB.getConnection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, me);
            if (filtered) {
                ps.setInt(2, categoryId);
                ps.setInt(3, cityId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> w = new HashMap<>();
                    w.put("id", rs.getInt("id"));
                    w.put("name", rs.getString("name"));
                    w.put("rating", rs.getDouble("rating"));
                    w.put("base_price", rs.getDouble("base_price"));
                    w.put("total_jobs", rs.getInt("total_jobs"));
                    w.put("categoryName", rs.getString("categoryName"));
                    w.put("isAvailable", rs.getBoolean("is_available"));
                    w.put("isFeatured", rs.getBoolean("isFeatured"));
                    w.put("isFavorite", true);
                    list.add(w);
                }
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("favorites", list);
        resp.getWriter().write(gson.toJson(out));
    }

    private Integer parseInt(String s) {
        try { return Integer.valueOf(s.trim()); } catch (Exception e) { return null; }
    }

    private void error(HttpServletResponse resp, String message) throws IOException {
        Map<String, Object> out = new HashMap<>();
        out.put("success", false);
        out.put("message", message);
        resp.getWriter().write(gson.toJson(out));
    }
}