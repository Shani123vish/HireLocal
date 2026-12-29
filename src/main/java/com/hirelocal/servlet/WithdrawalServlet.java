package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.util.*;

/**
 * Withdrawal flow
 * ---------------
 * request  (WORKER) : balance check -> amount is HELD (deducted from wallet) -> PENDING row
 * approve  (ADMIN)  : PENDING -> APPROVED   (money already held, so no wallet change)
 * reject   (ADMIN)  : PENDING -> REJECTED   + amount refunded to wallet
 * getHistory (WORKER): own withdrawals
 * list     (ADMIN)  : all withdrawals, optional status filter
 *
 * Why hold on request? A worker can't file 5 requests of Rs.500 against a Rs.500 balance.
 */
@WebServlet("/WithdrawalServlet")
public class WithdrawalServlet extends HttpServlet {

    private static final BigDecimal MIN_WITHDRAWAL = new BigDecimal("100");
    private static final Gson gson = new Gson();

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {

        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        HttpSession session = request.getSession(false);
        if (session == null || session.getAttribute("userId") == null) {
            sendError(response, "Please log in again");
            return;
        }

        int userId = (Integer) session.getAttribute("userId");
        String role = (String) session.getAttribute("userRole");
        String action = request.getParameter("action");

        if (action == null || action.trim().isEmpty()) {
            sendError(response, "Action is required");
            return;
        }

        try {
            switch (action) {
                case "request":
                    requireRole(role, "WORKER");
                    requestWithdrawal(request, response, userId);
                    break;

                case "getHistory":
                    requireRole(role, "WORKER");
                    getHistory(response, userId);
                    break;

                case "list":
                    requireAdmin(role);
                    listWithdrawals(request, response);
                    break;

                case "approve":
                    requireAdmin(role);
                    approveWithdrawal(request, response);
                    break;

                case "reject":
                    requireAdmin(role);
                    rejectWithdrawal(request, response);
                    break;

                default:
                    sendError(response, "Invalid action");
            }

        } catch (SecurityException e) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            sendError(response, "You are not allowed to do this");
        } catch (Exception e) {
            e.printStackTrace();
            sendError(response, "Something went wrong. Please try again.");
        }
    }

    // =========================================================
    // REQUEST  (worker)
    // =========================================================
    private void requestWithdrawal(HttpServletRequest request, HttpServletResponse response, int workerId)
            throws Exception {

        BigDecimal amount = parseAmount(request.getParameter("amount"));
        if (amount == null) {
            sendError(response, "Enter a valid amount");
            return;
        }
        if (amount.compareTo(MIN_WITHDRAWAL) < 0) {
            sendError(response, "Minimum withdrawal is \u20B9" + MIN_WITHDRAWAL.toPlainString());
            return;
        }

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                // Atomic: deduct only if balance is enough
                try (PreparedStatement hold = con.prepareStatement(
                        "UPDATE wallets SET balance = balance - ? WHERE user_id = ? AND balance >= ?")) {
                    hold.setBigDecimal(1, amount);
                    hold.setInt(2, workerId);
                    hold.setBigDecimal(3, amount);
                    if (hold.executeUpdate() == 0) {
                        con.rollback();
                        sendError(response, "Not enough balance in your wallet");
                        return;
                    }
                }

                int withdrawalId;
                try (PreparedStatement ins = con.prepareStatement(
                        "INSERT INTO withdrawals (worker_id, amount, status) VALUES (?, ?, 'PENDING')",
                        Statement.RETURN_GENERATED_KEYS)) {
                    ins.setInt(1, workerId);
                    ins.setBigDecimal(2, amount);
                    ins.executeUpdate();
                    try (ResultSet keys = ins.getGeneratedKeys()) {
                        keys.next();
                        withdrawalId = keys.getInt(1);
                    }
                }

                insertTransaction(con, workerId, "DEBIT", amount,
                        "Withdrawal #" + withdrawalId + " requested (on hold)");

                con.commit();

                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("message", "Withdrawal requested. Admin will review it soon.");
                result.put("withdrawalId", withdrawalId);
                response.getWriter().write(gson.toJson(result));

            } catch (Exception e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }
    }

    // =========================================================
    // HISTORY  (worker - own rows only)
    // =========================================================
    private void getHistory(HttpServletResponse response, int workerId) throws Exception {

        String sql = "SELECT id, amount, status, requested_at FROM withdrawals "
                   + "WHERE worker_id = ? ORDER BY requested_at DESC";

        List<Map<String, Object>> list = new ArrayList<>();

        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, workerId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new HashMap<>();
                    row.put("id", rs.getInt("id"));
                    row.put("amount", rs.getDouble("amount"));
                    row.put("status", rs.getString("status"));
                    Timestamp ts = rs.getTimestamp("requested_at");
                    row.put("requestedAt", ts != null ? ts.toString() : null);
                    list.add(row);
                }
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("withdrawals", list);
        response.getWriter().write(gson.toJson(result));
    }

    // =========================================================
    // LIST  (admin) - status = PENDING | APPROVED | REJECTED | ALL
    // =========================================================
    private void listWithdrawals(HttpServletRequest request, HttpServletResponse response) throws Exception {

        String status = request.getParameter("status");
        if (status == null || status.trim().isEmpty()) status = "PENDING";
        status = status.toUpperCase();

        boolean all = status.equals("ALL");
        if (!all && !status.equals("PENDING") && !status.equals("APPROVED") && !status.equals("REJECTED")) {
            sendError(response, "Invalid status");
            return;
        }

        String sql = "SELECT w.id, w.worker_id, w.amount, w.status, w.requested_at, u.name, u.phone "
                   + "FROM withdrawals w JOIN users u ON u.id = w.worker_id "
                   + (all ? "" : "WHERE w.status = ? ")
                   + "ORDER BY w.requested_at DESC";

        List<Map<String, Object>> list = new ArrayList<>();

        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            if (!all) ps.setString(1, status);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new HashMap<>();
                    row.put("id", rs.getInt("id"));
                    row.put("workerId", rs.getInt("worker_id"));
                    row.put("workerName", rs.getString("name"));
                    row.put("workerPhone", rs.getString("phone"));
                    row.put("amount", rs.getDouble("amount"));
                    row.put("status", rs.getString("status"));
                    Timestamp ts = rs.getTimestamp("requested_at");
                    row.put("requestedAt", ts != null ? ts.toString() : null);
                    list.add(row);
                }
            }
        }

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("withdrawals", list);
        response.getWriter().write(gson.toJson(result));
    }

    // =========================================================
    // APPROVE  (admin) - money was already held at request time
    // =========================================================
    private void approveWithdrawal(HttpServletRequest request, HttpServletResponse response) throws Exception {

        Integer withdrawalId = parseId(request.getParameter("withdrawalId"));
        if (withdrawalId == null) {
            sendError(response, "Invalid withdrawal ID");
            return;
        }

        int workerId;
        BigDecimal amount;

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT worker_id, amount, status FROM withdrawals WHERE id = ? FOR UPDATE")) {
                    ps.setInt(1, withdrawalId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            con.rollback();
                            sendError(response, "Withdrawal not found");
                            return;
                        }
                        if (!"PENDING".equalsIgnoreCase(rs.getString("status"))) {
                            String s = rs.getString("status");
                            con.rollback();
                            sendError(response, "Already " + s);
                            return;
                        }
                        workerId = rs.getInt("worker_id");
                        amount = rs.getBigDecimal("amount");
                    }
                }

                try (PreparedStatement up = con.prepareStatement(
                        "UPDATE withdrawals SET status = 'APPROVED' WHERE id = ?")) {
                    up.setInt(1, withdrawalId);
                    up.executeUpdate();
                }

                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }

        notifyWorker(workerId, "Your withdrawal of \u20B9" + amount.toPlainString() + " was approved.");

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "Withdrawal approved");
        response.getWriter().write(gson.toJson(result));
    }

    // =========================================================
    // REJECT  (admin) - refund the held amount
    // =========================================================
    private void rejectWithdrawal(HttpServletRequest request, HttpServletResponse response) throws Exception {

        Integer withdrawalId = parseId(request.getParameter("withdrawalId"));
        if (withdrawalId == null) {
            sendError(response, "Invalid withdrawal ID");
            return;
        }

        int workerId;
        BigDecimal amount;

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT worker_id, amount, status FROM withdrawals WHERE id = ? FOR UPDATE")) {
                    ps.setInt(1, withdrawalId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            con.rollback();
                            sendError(response, "Withdrawal not found");
                            return;
                        }
                        if (!"PENDING".equalsIgnoreCase(rs.getString("status"))) {
                            String s = rs.getString("status");
                            con.rollback();
                            sendError(response, "Already " + s);
                            return;
                        }
                        workerId = rs.getInt("worker_id");
                        amount = rs.getBigDecimal("amount");
                    }
                }

                try (PreparedStatement up = con.prepareStatement(
                        "UPDATE withdrawals SET status = 'REJECTED' WHERE id = ?")) {
                    up.setInt(1, withdrawalId);
                    up.executeUpdate();
                }

                // Refund the held amount
                try (PreparedStatement refund = con.prepareStatement(
                        "UPDATE wallets SET balance = balance + ? WHERE user_id = ?")) {
                    refund.setBigDecimal(1, amount);
                    refund.setInt(2, workerId);
                    refund.executeUpdate();
                }

                insertTransaction(con, workerId, "CREDIT", amount,
                        "Withdrawal #" + withdrawalId + " rejected - amount returned");

                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }

        notifyWorker(workerId, "Your withdrawal of \u20B9" + amount.toPlainString()
                + " was rejected. The amount is back in your wallet.");

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("message", "Withdrawal rejected and amount refunded");
        response.getWriter().write(gson.toJson(result));
    }

    // =========================================================
    // HELPERS
    // =========================================================
    private void insertTransaction(Connection con, int userId, String type, BigDecimal amount, String desc)
            throws SQLException {
        // NOTE: transactions.job_id must allow NULL (see database/withdrawals.sql)
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO transactions (user_id, type, amount, description) VALUES (?, ?, ?, ?)")) {
            ps.setInt(1, userId);
            ps.setString(2, type);
            ps.setBigDecimal(3, amount);
            ps.setString(4, desc);
            ps.executeUpdate();
        }
    }

    /** Notification failure must never undo a committed withdrawal. */
    private void notifyWorker(int workerId, String message) {
        try {
            new NotificationDAO().sendNotification(workerId, message);
            NotificationSocket.sendNotification(workerId,
                    gson.toJson(Map.of("type", "WITHDRAWAL", "message", message)));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private BigDecimal parseAmount(String s) {
        if (s == null || s.trim().isEmpty()) return null;
        try {
            BigDecimal v = new BigDecimal(s.trim()).setScale(2, RoundingMode.HALF_UP);
            return v.signum() > 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Integer parseId(String s) {
        try {
            return Integer.valueOf(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private void requireRole(String actual, String expected) {
        if (!expected.equals(actual)) throw new SecurityException();
    }

    private void requireAdmin(String role) {
        if (!"ADMIN".equals(role) && !"SUPER_ADMIN".equals(role)) throw new SecurityException();
    }

    private void sendError(HttpServletResponse response, String message) throws IOException {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("message", message);
        response.getWriter().write(gson.toJson(result));
    }
}