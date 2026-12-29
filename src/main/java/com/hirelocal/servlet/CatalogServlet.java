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
 * Cities and service categories.
 * GET  public                       (no login - the register page needs it)
 * POST add     type, name           (admin)   type = city | category
 * POST rename  type, id, name       (admin)
 * POST delete  type, id             (admin)   fails with a clear message if the city/category is in use
 */
@WebServlet("/CatalogServlet")
public class CatalogServlet extends HttpServlet {

    private static final Gson gson = new Gson();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");
        try {
            if ("public".equals(req.getParameter("action"))) {
                Map<String, Object> out = new HashMap<>();
                out.put("success", true);
                out.put("cities", names("cities"));
                out.put("categories", names("service_categories"));
                resp.getWriter().write(gson.toJson(out));
            } else {
                error(resp, "Invalid action");
            }
        } catch (Exception e) {
            e.printStackTrace();
            error(resp, "Could not load the list");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");

        if (!Auth.isAdmin(req)) {
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            error(resp, "You are not allowed to do this");
            return;
        }

        String table = tableFor(req.getParameter("type"));
        String action = req.getParameter("action");
        if (table == null || action == null) { error(resp, "Invalid request"); return; }

        try (Connection con = GigNestDB.getConnection()) {
            switch (action) {
                case "add": {
                    String name = cleanName(req.getParameter("name"));
                    if (name == null) { error(resp, "Name must be 2-50 characters"); return; }
                    if (exists(con, table, name, -1)) { error(resp, "\"" + name + "\" already exists"); return; }
                    try (PreparedStatement ps = con.prepareStatement("INSERT INTO " + table + " (name) VALUES (?)")) {
                        ps.setString(1, name);
                        ps.executeUpdate();
                    }
                    ok(resp, "Added");
                    break;
                }
                case "rename": {
                    Integer id = parseInt(req.getParameter("id"));
                    String name = cleanName(req.getParameter("name"));
                    if (id == null || name == null) { error(resp, "Name must be 2-50 characters"); return; }
                    if (exists(con, table, name, id)) { error(resp, "\"" + name + "\" already exists"); return; }
                    try (PreparedStatement ps = con.prepareStatement("UPDATE " + table + " SET name = ? WHERE id = ?")) {
                        ps.setString(1, name);
                        ps.setInt(2, id);
                        ps.executeUpdate();
                    }
                    ok(resp, "Renamed");
                    break;
                }
                case "delete": {
                    Integer id = parseInt(req.getParameter("id"));
                    if (id == null) { error(resp, "Invalid id"); return; }
                    try (PreparedStatement ps = con.prepareStatement("DELETE FROM " + table + " WHERE id = ?")) {
                        ps.setInt(1, id);
                        ps.executeUpdate();
                    } catch (SQLIntegrityConstraintViolationException inUse) {
                        error(resp, "This is used by existing users or jobs, so it can't be deleted. Rename it instead.");
                        return;
                    }
                    ok(resp, "Deleted");
                    break;
                }
                default:
                    error(resp, "Invalid action");
            }
        } catch (Exception e) {
            e.printStackTrace();
            error(resp, "Something went wrong. Please try again.");
        }
    }

    // table names are whitelisted here - never taken from the request
    private String tableFor(String type) {
        if ("city".equals(type)) return "cities";
        if ("category".equals(type)) return "service_categories";
        return null;
    }

    private List<Map<String, Object>> names(String table) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT id, name FROM " + table + " ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new HashMap<>();
                m.put("id", rs.getInt("id"));
                m.put("name", rs.getString("name"));
                list.add(m);
            }
        }
        return list;
    }

    private boolean exists(Connection con, String table, String name, int exceptId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM " + table + " WHERE LOWER(name) = LOWER(?) AND id <> ?")) {
            ps.setString(1, name);
            ps.setInt(2, exceptId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }

    private String cleanName(String s) {
        if (s == null) return null;
        s = s.trim().replaceAll("\\s+", " ");
        return (s.length() < 2 || s.length() > 50) ? null : s;
    }

    private Integer parseInt(String s) {
        try { return Integer.valueOf(s.trim()); } catch (Exception e) { return null; }
    }

    private void ok(HttpServletResponse resp, String message) throws IOException {
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("message", message);
        resp.getWriter().write(gson.toJson(out));
    }

    private void error(HttpServletResponse resp, String message) throws IOException {
        Map<String, Object> out = new HashMap<>();
        out.put("success", false);
        out.put("message", message);
        resp.getWriter().write(gson.toJson(out));
    }
}