package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/**
 * Admin announcements.
 * GET  list                                (any logged-in user: sees ALL + their own role; admin sees everything)
 * POST create  title, body, audience       (admin)  -> saved, added to every target user's notifications, pushed live to online users
 * POST delete  id                          (admin)
 */
@WebServlet("/AnnouncementServlet")
public class AnnouncementServlet extends HttpServlet {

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
        if (me == null) { error(resp, "Please log in again"); return; }

        String action = req.getParameter("action");
        if (action == null) action = "";
        boolean post = "POST".equals(req.getMethod());

        try {
            switch (action) {
                case "list":
                    list(req, resp);
                    break;
                case "create":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    if (!post) { error(resp, "Use POST"); break; }
                    create(req, resp, me);
                    break;
                case "delete":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    if (!post) { error(resp, "Use POST"); break; }
                    delete(req, resp);
                    break;
                default:
                    error(resp, "Invalid action");
            }
        } catch (SecurityException e) {
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            error(resp, "You are not allowed to do this");
        } catch (Exception e) {
            e.printStackTrace();
            error(resp, "Something went wrong. Please try again.");
        }
    }

    private void list(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        boolean admin = Auth.isAdmin(req);
        String role = Auth.role(req);

        String sql = "SELECT id, title, body, audience, created_at FROM announcements "
                   + (admin ? "" : "WHERE audience IN ('ALL', ?) ")
                   + "ORDER BY id DESC LIMIT " + (admin ? 50 : 5);

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = GigNestDB.getConnection(); PreparedStatement ps = con.prepareStatement(sql)) {
            if (!admin) ps.setString(1, role);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("title", rs.getString("title"));
                    m.put("body", rs.getString("body"));
                    m.put("audience", rs.getString("audience"));
                    Timestamp ts = rs.getTimestamp("created_at");
                    m.put("createdAt", ts == null ? "" : ts.toString().substring(0, 16));
                    list.add(m);
                }
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("announcements", list);
        resp.getWriter().write(gson.toJson(out));
    }

    private void create(HttpServletRequest req, HttpServletResponse resp, int adminId) throws Exception {
        String title = req.getParameter("title");
        String body = req.getParameter("body");
        String audience = req.getParameter("audience");

        if (title == null || title.trim().length() < 3 || title.trim().length() > 100) { error(resp, "Title must be 3-100 characters"); return; }
        if (body == null || body.trim().length() < 3 || body.trim().length() > 500) { error(resp, "Message must be 3-500 characters"); return; }
        if (audience == null || !Arrays.asList("ALL", "CUSTOMER", "WORKER").contains(audience)) audience = "ALL";
        title = title.trim();
        body = body.trim();

        try (Connection con = GigNestDB.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO announcements (title, body, audience, created_by) VALUES (?, ?, ?, ?)")) {
                ps.setString(1, title);
                ps.setString(2, body);
                ps.setString(3, audience);
                ps.setInt(4, adminId);
                ps.executeUpdate();
            }

            // drop it into the bell-icon notifications of every target user
            String text = "\uD83D\uDCE2 " + title + ": " + body;
            String sql = "INSERT INTO notifications (user_id, message) SELECT id, ? FROM users WHERE is_active = 1 AND "
                       + (audience.equals("ALL") ? "role IN ('CUSTOMER','WORKER')" : "role = ?");
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                ps.setString(1, text);
                if (!audience.equals("ALL")) ps.setString(2, audience);
                ps.executeUpdate();
            }
        }

        // live push (online users of the right role get it; others see it in their bell next time)
        NotificationSocket.broadcast(gson.toJson(Map.of(
                "type", "ANNOUNCEMENT", "audience", audience, "message", "\uD83D\uDCE2 " + title)));

        resp.getWriter().write("{\"success\":true,\"message\":\"Announcement sent\"}");
    }

    private void delete(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        int id;
        try { id = Integer.parseInt(req.getParameter("id").trim()); } catch (Exception e) { error(resp, "Invalid id"); return; }
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement("DELETE FROM announcements WHERE id = ?")) {
            ps.setInt(1, id);
            ps.executeUpdate();
        }
        resp.getWriter().write("{\"success\":true}");
    }

    private void error(HttpServletResponse resp, String message) throws IOException {
        Map<String, Object> out = new HashMap<>();
        out.put("success", false);
        out.put("message", message);
        resp.getWriter().write(gson.toJson(out));
    }
}