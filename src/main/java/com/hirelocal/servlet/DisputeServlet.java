package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.util.*;

/**
 * Disputes and refunds.
 *
 * CUSTOMER  POST raise      jobId, reason         (only for paid jobs, one dispute per job)
 * CUSTOMER  GET  myStatus                         -> {jobId: status}
 * ADMIN     GET  list       status                (OPEN | REFUNDED | REJECTED | ALL)
 * ADMIN     POST resolve    disputeId, decision (REFUND | REJECT), refundAmount?, note?
 *
 * Refund: customer wallet gets the refund amount. Worker wallet is debited their share of it
 * (amount - commission, in proportion), and the commission part is taken off commission_due.
 */
@WebServlet("/DisputeServlet")
public class DisputeServlet extends HttpServlet {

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
                case "raise":
                    requireRole(req, "CUSTOMER");
                    if (!post) { error(resp, "Use POST"); break; }
                    raise(req, resp, me);
                    break;
                case "myStatus":
                    requireRole(req, "CUSTOMER");
                    myStatus(resp, me);
                    break;
                case "list":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    list(req, resp);
                    break;
                case "resolve":
                    if (!Auth.isAdmin(req)) throw new SecurityException();
                    if (!post) { error(resp, "Use POST"); break; }
                    resolve(req, resp, me);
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

    // ------------------------------------------------------------------ raise
    private void raise(HttpServletRequest req, HttpServletResponse resp, int me) throws Exception {
        Integer jobId = parseInt(req.getParameter("jobId"));
        String reason = req.getParameter("reason");
        if (jobId == null) { error(resp, "Invalid job"); return; }
        if (reason == null || reason.trim().length() < 10) { error(resp, "Please describe the problem (at least 10 characters)"); return; }
        reason = reason.trim();
        if (reason.length() > 500) reason = reason.substring(0, 500);

        int workerId;
        try (Connection con = GigNestDB.getConnection()) {

            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT e.worker_id, e.status FROM escrow e JOIN jobs j ON j.id = e.job_id "
                  + "WHERE e.job_id = ? AND j.customer_id = ?")) {
                ps.setInt(1, jobId);
                ps.setInt(2, me);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) { error(resp, "You can report a problem only for a job you have paid for"); return; }
                    if (!"RELEASED".equals(rs.getString("status"))) { error(resp, "This payment can no longer be disputed"); return; }
                    workerId = rs.getInt("worker_id");
                }
            }

            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO disputes (job_id, raised_by, reason) VALUES (?, ?, ?)")) {
                ps.setInt(1, jobId);
                ps.setInt(2, me);
                ps.setString(3, reason);
                ps.executeUpdate();
            } catch (SQLIntegrityConstraintViolationException dup) {
                error(resp, "You have already reported a problem for this job");
                return;
            }
        }

        notify(workerId, "A problem was reported on Job ID: " + jobId + ". Admin will review it.", "DISPUTE");
        resp.getWriter().write("{\"success\":true,\"message\":\"Report sent. Admin will review it and update you.\"}");
    }

    private void myStatus(HttpServletResponse resp, int me) throws Exception {
        Map<String, String> map = new HashMap<>();
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT job_id, status FROM disputes WHERE raised_by = ?")) {
            ps.setInt(1, me);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) map.put(String.valueOf(rs.getInt("job_id")), rs.getString("status"));
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("disputes", map);
        resp.getWriter().write(gson.toJson(out));
    }

    // ------------------------------------------------------------------- list
    private void list(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        String status = req.getParameter("status");
        if (status == null || status.isEmpty()) status = "OPEN";
        status = status.toUpperCase();
        boolean all = status.equals("ALL");
        if (!all && !Arrays.asList("OPEN", "REFUNDED", "REJECTED").contains(status)) { error(resp, "Invalid status"); return; }

        String sql = "SELECT d.id, d.job_id, d.reason, d.status, d.refund_amount, d.admin_note, d.created_at, "
                   + "cu.name AS customerName, wu.name AS workerName, e.amount, e.commission "
                   + "FROM disputes d JOIN escrow e ON e.job_id = d.job_id "
                   + "JOIN users cu ON cu.id = e.customer_id JOIN users wu ON wu.id = e.worker_id "
                   + (all ? "" : "WHERE d.status = ? ")
                   + "ORDER BY d.id DESC";

        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = GigNestDB.getConnection(); PreparedStatement ps = con.prepareStatement(sql)) {
            if (!all) ps.setString(1, status);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new HashMap<>();
                    m.put("id", rs.getInt("id"));
                    m.put("jobId", rs.getInt("job_id"));
                    m.put("reason", rs.getString("reason"));
                    m.put("status", rs.getString("status"));
                    m.put("refundAmount", rs.getDouble("refund_amount"));
                    m.put("adminNote", rs.getString("admin_note"));
                    m.put("customerName", rs.getString("customerName"));
                    m.put("workerName", rs.getString("workerName"));
                    m.put("amount", rs.getDouble("amount"));
                    m.put("commission", rs.getDouble("commission"));
                    Timestamp ts = rs.getTimestamp("created_at");
                    m.put("createdAt", ts == null ? "" : ts.toString().substring(0, 16));
                    list.add(m);
                }
            }
        }
        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("disputes", list);
        resp.getWriter().write(gson.toJson(out));
    }

    // ---------------------------------------------------------------- resolve
    private void resolve(HttpServletRequest req, HttpServletResponse resp, int adminId) throws Exception {
        Integer disputeId = parseInt(req.getParameter("disputeId"));
        String decision = req.getParameter("decision");
        String note = req.getParameter("note");
        if (note != null && note.length() > 300) note = note.substring(0, 300);
        if (disputeId == null || decision == null || !(decision.equals("REFUND") || decision.equals("REJECT"))) {
            error(resp, "Invalid request");
            return;
        }

        int jobId, workerId, customerId;
        BigDecimal refund = BigDecimal.ZERO;

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                BigDecimal amount, commission;
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT d.job_id, d.status, e.amount, e.commission, e.worker_id, e.customer_id, e.status AS escrowStatus "
                      + "FROM disputes d JOIN escrow e ON e.job_id = d.job_id WHERE d.id = ? FOR UPDATE")) {
                    ps.setInt(1, disputeId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) { con.rollback(); error(resp, "Dispute not found"); return; }
                        if (!"OPEN".equals(rs.getString("status"))) {
                            String s = rs.getString("status");
                            con.rollback();
                            error(resp, "Already " + s);
                            return;
                        }
                        jobId = rs.getInt("job_id");
                        amount = rs.getBigDecimal("amount");
                        commission = rs.getBigDecimal("commission");
                        workerId = rs.getInt("worker_id");
                        customerId = rs.getInt("customer_id");

                        if (decision.equals("REFUND") && !"RELEASED".equals(rs.getString("escrowStatus"))) {
                            con.rollback();
                            error(resp, "This payment was already refunded");
                            return;
                        }
                    }
                }

                if (decision.equals("REFUND")) {
                    String raw = req.getParameter("refundAmount");
                    refund = (raw == null || raw.trim().isEmpty()) ? amount : parseAmount(raw);
                    if (refund == null || refund.signum() <= 0 || refund.compareTo(amount) > 0) {
                        con.rollback();
                        error(resp, "Refund must be between 1 and " + amount.toPlainString());
                        return;
                    }

                    BigDecimal ratio = refund.divide(amount, 6, RoundingMode.HALF_UP);
                    BigDecimal workerDebit = amount.subtract(commission).multiply(ratio).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal commissionBack = commission.multiply(ratio).setScale(2, RoundingMode.HALF_UP);

                    // customer gets the refund
                    int n;
                    try (PreparedStatement ps = con.prepareStatement("UPDATE wallets SET balance = balance + ? WHERE user_id = ?")) {
                        ps.setBigDecimal(1, refund);
                        ps.setInt(2, customerId);
                        n = ps.executeUpdate();
                    }
                    if (n == 0) {
                        try (PreparedStatement ps = con.prepareStatement("INSERT INTO wallets (user_id, balance) VALUES (?, ?)")) {
                            ps.setInt(1, customerId);
                            ps.setBigDecimal(2, refund);
                            ps.executeUpdate();
                        }
                    }

                    // worker gives back their share (balance may go negative - they owe it)
                    try (PreparedStatement ps = con.prepareStatement("UPDATE wallets SET balance = balance - ? WHERE user_id = ?")) {
                        ps.setBigDecimal(1, workerDebit);
                        ps.setInt(2, workerId);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = con.prepareStatement(
                            "UPDATE worker_profiles SET total_earned = GREATEST(total_earned - ?, 0), "
                          + "commission_due = GREATEST(commission_due - ?, 0) WHERE user_id = ?")) {
                        ps.setBigDecimal(1, workerDebit);
                        ps.setBigDecimal(2, commissionBack);
                        ps.setInt(3, workerId);
                        ps.executeUpdate();
                    }

                    txn(con, customerId, jobId, "CREDIT", refund, "Refund for job #" + jobId + " (dispute)");
                    txn(con, workerId, jobId, "DEBIT", workerDebit, "Refund deducted for job #" + jobId + " (dispute)");

                    if (refund.compareTo(amount) == 0) {
                        try (PreparedStatement ps = con.prepareStatement("UPDATE escrow SET status = 'REFUNDED' WHERE job_id = ?")) {
                            ps.setInt(1, jobId);
                            ps.executeUpdate();
                        }
                    }
                }

                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE disputes SET status = ?, refund_amount = ?, admin_note = ?, resolved_at = NOW() WHERE id = ?")) {
                    ps.setString(1, decision.equals("REFUND") ? "REFUNDED" : "REJECTED");
                    ps.setBigDecimal(2, refund);
                    ps.setString(3, note);
                    ps.setInt(4, disputeId);
                    ps.executeUpdate();
                }

                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }

        if (decision.equals("REFUND")) {
            notify(customerId, "Your report on Job ID: " + jobId + " was accepted. \u20B9" + refund.toPlainString()
                    + " was refunded to your wallet.", "DISPUTE");
            notify(workerId, "A refund of \u20B9" + refund.toPlainString() + " was issued to the customer for Job ID: "
                    + jobId + ". Your share was deducted.", "DISPUTE");
        } else {
            notify(customerId, "Your report on Job ID: " + jobId + " was reviewed and closed without a refund.", "DISPUTE");
            notify(workerId, "The report on Job ID: " + jobId + " was closed in your favour.", "DISPUTE");
        }

        Map<String, Object> out = new HashMap<>();
        out.put("success", true);
        out.put("message", decision.equals("REFUND") ? "Refund issued" : "Dispute rejected");
        resp.getWriter().write(gson.toJson(out));
    }

    // ---------------------------------------------------------------- helpers
    private void txn(Connection con, int userId, int jobId, String type, BigDecimal amount, String desc) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO transactions (user_id, job_id, type, amount, description) VALUES (?, ?, ?, ?, ?)")) {
            ps.setInt(1, userId);
            ps.setInt(2, jobId);
            ps.setString(3, type);
            ps.setBigDecimal(4, amount);
            ps.setString(5, desc);
            ps.executeUpdate();
        }
    }

    private void notify(int userId, String message, String type) {
        try {
            new NotificationDAO().sendNotification(userId, message);
            NotificationSocket.sendNotification(userId, gson.toJson(Map.of("type", type, "message", message)));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void requireRole(HttpServletRequest req, String role) {
        if (!role.equals(Auth.role(req))) throw new SecurityException();
    }

    private BigDecimal parseAmount(String s) {
        try { return new BigDecimal(s.trim()).setScale(2, RoundingMode.HALF_UP); } catch (Exception e) { return null; }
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