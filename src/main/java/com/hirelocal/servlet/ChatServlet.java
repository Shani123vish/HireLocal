package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.util.ContactFilter;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/**
 * In-app chat between the customer and the worker of one job.
 * Messages with phone numbers / emails / off-app payment talk are blocked and logged in chat_flags.
 *
 * GET  history      jobId, after       (customer or worker of that job)
 * POST send         jobId, body        (customer or worker of that job)
 * GET  flags        status             (admin)
 * POST resolveFlag  flagId, decision   WARN | DISMISS   (admin)
 */
@WebServlet("/ChatServlet")
public class ChatServlet extends HttpServlet {

    private static final Gson gson = new Gson();
    private static final int MAX_LEN = 500;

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
        if (me == null) {
            error(resp, "Please log in again");
            return;
        }

        String action = req.getParameter("action");
        if (action == null) action = "";

        try {
            switch (action) {
                case "history":
                    history(req, resp, me);
                    break;
                case "send":
                    if (!"POST".equals(req.getMethod())) { error(resp, "Use POST"); break; }
                    send(req, resp, me);
                    break;
                case "unread":
                    unread(resp, me);
                    break;
                case "flags":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    listFlags(req, resp);
                    break;
                case "resolveFlag":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    resolveFlag(req, resp);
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

    // ---------------------------------------------------------------- history
    private void history(HttpServletRequest req, HttpServletResponse resp, int me) throws Exception {
        Integer jobId = parseInt(req.getParameter("jobId"));
        if (jobId == null) { error(resp, "Invalid job"); return; }
        int after = Optional.ofNullable(parseInt(req.getParameter("after"))).orElse(0);

        try (Connection con = GigNestDB.getConnection()) {
            int[] ctx = loadContext(con, jobId, me);       // {customerId, workerId}
            if (ctx == null) { error(resp, "Chat is not available for this job"); return; }
            int partnerId = (me == ctx[0]) ? ctx[1] : ctx[0];

            List<Map<String, Object>> list = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT id, sender_id, body, created_at FROM messages "
                  + "WHERE job_id = ? AND id > ? ORDER BY id ASC LIMIT 200")) {
                ps.setInt(1, jobId);
                ps.setInt(2, after);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        Map<String, Object> m = new HashMap<>();
                        m.put("id", rs.getInt("id"));
                        m.put("mine", rs.getInt("sender_id") == me);
                        m.put("body", rs.getString("body"));
                        Timestamp ts = rs.getTimestamp("created_at");
                        m.put("createdAt", ts == null ? "" : ts.toString().substring(0, 16));
                        list.add(m);
                    }
                }
            }

            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE messages SET is_read = 1 WHERE job_id = ? AND receiver_id = ? AND is_read = 0")) {
                ps.setInt(1, jobId);
                ps.setInt(2, me);
                ps.executeUpdate();
            }

            String partnerName = "";
            try (PreparedStatement ps = con.prepareStatement("SELECT name FROM users WHERE id = ?")) {
                ps.setInt(1, partnerId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) partnerName = rs.getString("name");
                }
            }

            Map<String, Object> out = new HashMap<>();
            out.put("success", true);
            out.put("partnerName", partnerName);
            out.put("messages", list);
            resp.getWriter().write(gson.toJson(out));
        }
    }

    // ------------------------------------------------------------------- send
    private void send(HttpServletRequest req, HttpServletResponse resp, int me) throws Exception {
        Integer jobId = parseInt(req.getParameter("jobId"));
        String body = req.getParameter("body");
        if (jobId == null) { error(resp, "Invalid job"); return; }
        if (body == null || body.trim().isEmpty()) { error(resp, "Type a message first"); return; }
        body = body.trim();
        if (body.length() > MAX_LEN) { error(resp, "Message is too long (max " + MAX_LEN + " characters)"); return; }

        try (Connection con = GigNestDB.getConnection()) {
            int[] ctx = loadContext(con, jobId, me);
            if (ctx == null) { error(resp, "Chat is not available for this job"); return; }
            int partnerId = (me == ctx[0]) ? ctx[1] : ctx[0];

            String reason = ContactFilter.detect(body);
            if (reason != null) {
                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO chat_flags (job_id, user_id, body, reason) VALUES (?, ?, ?, ?)")) {
                    ps.setInt(1, jobId);
                    ps.setInt(2, me);
                    ps.setString(3, body);
                    ps.setString(4, reason);
                    ps.executeUpdate();
                }
                Map<String, Object> out = new HashMap<>();
                out.put("success", false);
                out.put("blocked", true);
                out.put("message", "Message not sent. Phone numbers, emails and off-app payments are not allowed. "
                        + "Keep the chat and payment inside HireLocal - it protects you if something goes wrong.");
                resp.getWriter().write(gson.toJson(out));
                return;
            }

            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO messages (job_id, sender_id, receiver_id, body) VALUES (?, ?, ?, ?)")) {
                ps.setInt(1, jobId);
                ps.setInt(2, me);
                ps.setInt(3, partnerId);
                ps.setString(4, body);
                ps.executeUpdate();
            }

            // tell the other person right away (toast on their dashboard if it is open)
            NotificationSocket.sendNotification(partnerId, gson.toJson(Map.of(
                    "type", "CHAT", "jobId", jobId, "message", "\uD83D\uDCAC New message on Job ID: " + jobId)));

            resp.getWriter().write("{\"success\":true}");
        }
    }

    // ----------------------------------------------------------------- unread
    /** {jobId: unreadCount} for the logged-in user - used for the badge on the Chat buttons. */
    private void unread(HttpServletResponse resp, int me) throws Exception {
        Map<String, Integer> counts = new HashMap<>();
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT job_id, COUNT(*) AS c FROM messages WHERE receiver_id = ? AND is_read = 0 GROUP BY job_id")) {
            ps.setInt(1, me);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) counts.put(String.valueOf(rs.getInt("job_id")), rs.getInt("c"));
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("unread", counts);
        resp.getWriter().write(gson.toJson(out));
    }

    /** Returns {customerId, workerId} if `me` is a participant of a live (not rejected) assignment, else null. */
    private int[] loadContext(Connection con, int jobId, int me) throws SQLException {
        String sql = "SELECT j.customer_id, ja.worker_id FROM jobs j "
                   + "JOIN job_assignments ja ON ja.job_id = j.id "
                   + "WHERE j.id = ? AND ja.status <> 'REJECTED' ORDER BY ja.id DESC LIMIT 1";
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, jobId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                int customerId = rs.getInt("customer_id");
                int workerId = rs.getInt("worker_id");
                if (me != customerId && me != workerId) return null;
                return new int[] { customerId, workerId };
            }
        }
    }

    // ------------------------------------------------------------ admin: flags
    private void listFlags(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        String status = req.getParameter("status");
        if (status == null || !Arrays.asList("OPEN", "WARNED", "DISMISSED").contains(status)) status = "OPEN";

        String sql = "SELECT f.id, f.job_id, f.user_id, u.name, u.role, f.body, f.reason, f.status, f.created_at, "
                   + "(SELECT COUNT(*) FROM chat_flags x WHERE x.user_id = f.user_id) AS totalFlags "
                   + "FROM chat_flags f JOIN users u ON u.id = f.user_id "
                   + "WHERE f.status = ? ORDER BY f.id DESC LIMIT 100";

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = GigNestDB.getConnection(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, status);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("jobId", rs.getInt("job_id"));
                    m.put("userId", rs.getInt("user_id"));
                    m.put("userName", rs.getString("name"));
                    m.put("role", rs.getString("role"));
                    m.put("body", rs.getString("body"));
                    m.put("reason", rs.getString("reason"));
                    m.put("status", rs.getString("status"));
                    m.put("totalFlags", rs.getInt("totalFlags"));
                    Timestamp ts = rs.getTimestamp("created_at");
                    m.put("createdAt", ts == null ? "" : ts.toString().substring(0, 16));
                    list.add(m);
                }
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("flags", list);
        resp.getWriter().write(gson.toJson(out));
    }

    private void resolveFlag(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        Integer flagId = parseInt(req.getParameter("flagId"));
        String decision = req.getParameter("decision");
        if (flagId == null || decision == null || !(decision.equals("WARN") || decision.equals("DISMISS"))) {
            error(resp, "Invalid request");
            return;
        }

        int userId = -1;
        try (Connection con = GigNestDB.getConnection()) {
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT user_id FROM chat_flags WHERE id = ? AND status = 'OPEN'")) {
                ps.setInt(1, flagId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) { error(resp, "Flag not found or already handled"); return; }
                    userId = rs.getInt("user_id");
                }
            }
            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE chat_flags SET status = ? WHERE id = ? AND status = 'OPEN'")) {
                ps.setString(1, decision.equals("WARN") ? "WARNED" : "DISMISSED");
                ps.setInt(2, flagId);
                ps.executeUpdate();
            }
        }

        if (decision.equals("WARN")) {
            String msg = "Warning: sharing contact details or arranging payment outside HireLocal is against our rules. "
                       + "Repeated violations can lead to account suspension.";
            new NotificationDAO().sendNotification(userId, msg);
            NotificationSocket.sendNotification(userId, gson.toJson(Map.of("type", "WARNING", "message", msg)));
        }
        resp.getWriter().write("{\"success\":true}");
    }

    // ---------------------------------------------------------------- helpers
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