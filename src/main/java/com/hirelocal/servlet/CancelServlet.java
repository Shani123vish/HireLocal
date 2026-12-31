package com.hirelocal.servlet;

import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;

@WebServlet("/CancelServlet")
public class CancelServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        Integer customerId = Auth.userId(request);
        if (customerId == null || !"CUSTOMER".equals(Auth.role(request))) {
            fail(response, "Please login as a customer");
            return;
        }

        int jobId;
        try {
            jobId = Integer.parseInt(request.getParameter("jobId"));
        } catch (NumberFormatException e) {
            fail(response, "Invalid request");
            return;
        }

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                // lock the customer so two quick clicks are counted one after the other
                first(con, "SELECT id FROM users WHERE id = ? FOR UPDATE", customerId);

                // only the customer's own job, and only before work has started
                if (first(con, "SELECT id FROM jobs WHERE id = ? AND customer_id = ? "
                        + "AND status IN ('PENDING','ASSIGNED') FOR UPDATE", jobId, customerId) == -1) {
                    con.rollback();
                    fail(response, "This booking cannot be cancelled");
                    return;
                }

                int count = first(con,
                        "SELECT COUNT(*) FROM cancellations WHERE customer_id = ?", customerId) + 1;
                int penalty = count == 2 ? 10 : count == 3 ? 25 : count > 3 ? 50 : 0;
                boolean blocked = count >= 3;

                // never take the wallet below zero: deduct only what is there
                int deducted = 0;
                if (penalty > 0) {
                    int balance = first(con,
                            "SELECT FLOOR(balance) FROM wallets WHERE user_id = ? FOR UPDATE", customerId);
                    deducted = Math.max(0, Math.min(penalty, balance));
                    if (deducted > 0) {
                        update(con, "UPDATE wallets SET balance = balance - ? WHERE user_id = ?",
                                deducted, customerId);
                    }
                }

                update(con, "INSERT INTO cancellations (customer_id, job_id, cancel_count, "
                        + "penalty_amount, is_blocked, blocked_until) VALUES (?, ?, ?, ?, ?, "
                        + (blocked ? "NOW() + INTERVAL 1 HOUR" : "NULL") + ")",
                        customerId, jobId, count, deducted, blocked ? 1 : 0);

                int workerId = first(con, "SELECT worker_id FROM job_assignments "
                        + "WHERE job_id = ? AND status IN ('REQUESTED','ACCEPTED')", jobId);

                update(con, "UPDATE job_assignments SET status = 'REJECTED' "
                        + "WHERE job_id = ? AND status IN ('REQUESTED','ACCEPTED')", jobId);
                update(con, "UPDATE jobs SET status = 'CANCELLED' WHERE id = ?", jobId);
                con.commit();

                if (workerId != -1) notifyWorker(workerId, jobId);

                response.getWriter().write("{\"success\": true, \"penalty\": " + deducted
                        + ", \"cancelCount\": " + count + ", \"blocked\": " + blocked + "}");
            } catch (Exception e) {
                con.rollback();
                throw e;
            }
        } catch (Exception e) {
            e.printStackTrace();
            fail(response, "Cancellation failed");
        }
    }

    /** First column of the first row, or -1 when there is no row. */
    private int first(Connection con, String sql, int... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setInt(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : -1;
            }
        }
    }

    private void update(Connection con, String sql, int... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setInt(i + 1, params[i]);
            ps.executeUpdate();
        }
    }

    private void notifyWorker(int workerId, int jobId) {
        try {
            String msg = "The customer cancelled the booking (Job ID: " + jobId + ").";
            new NotificationDAO().sendNotification(workerId, msg);
            NotificationSocket.sendNotification(workerId,
                    "{\"type\":\"JOB_CANCELLED\",\"message\":\"" + msg + "\"}");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void fail(HttpServletResponse response, String message) throws IOException {
        response.getWriter().write("{\"success\": false, \"message\": \"" + message + "\"}");
    }
}
