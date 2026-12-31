package com.hirelocal.servlet;

import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;

@WebServlet("/BookingServlet")
public class BookingServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        Integer userId = Auth.userId(request);
        if (userId == null) {
            fail(response, "Please login first");
            return;
        }

        String action = request.getParameter("action");
        try {
            if ("assign".equals(action)) {
                assign(request, response, userId);
            } else if ("updateStatus".equals(action)) {
                updateStatus(request, response, userId);
            } else {
                fail(response, "Invalid action");
            }
        } catch (NumberFormatException e) {
            fail(response, "Invalid request");
        } catch (Exception e) {
            e.printStackTrace();
            fail(response, "Something went wrong. Please try again.");
        }
    }

    /** Customer sends a request to a worker, only for the customer's own pending job. */
    private void assign(HttpServletRequest request, HttpServletResponse response, int customerId)
            throws Exception {
        if (!"CUSTOMER".equals(Auth.role(request))) {
            fail(response, "Only customers can book");
            return;
        }
        int jobId = Integer.parseInt(request.getParameter("jobId"));
        int workerId = Integer.parseInt(request.getParameter("workerId"));

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                if (!exists(con, "SELECT id FROM jobs WHERE id = ? AND customer_id = ? "
                        + "AND status = 'PENDING' FOR UPDATE", jobId, customerId)) {
                    con.rollback();
                    fail(response, "This job cannot be booked");
                    return;
                }
                if (!exists(con, "SELECT user_id FROM worker_profiles WHERE user_id = ? "
                        + "AND is_verified = 1 AND is_available = 1", workerId)) {
                    con.rollback();
                    fail(response, "This worker is not available");
                    return;
                }
                update(con, "INSERT INTO job_assignments (job_id, worker_id, status) "
                        + "VALUES (?, ?, 'REQUESTED')", jobId, workerId);
                update(con, "UPDATE jobs SET status = 'ASSIGNED' WHERE id = ?", jobId);
                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            }
        }

        notifyUser(workerId, "NEW_JOB", "New job request received! Job ID: " + jobId);
        response.getWriter().write("{\"success\": true}");
    }

    /** Worker changes the status of their own assignment. */
    private void updateStatus(HttpServletRequest request, HttpServletResponse response, int workerId)
            throws Exception {
        if (!"WORKER".equals(Auth.role(request))) {
            fail(response, "Only workers can update job status");
            return;
        }
        int jobId = Integer.parseInt(request.getParameter("jobId"));
        String status = request.getParameter("status");

        // new status -> the status it must currently be in, and the matching job status
        String required;
        String jobStatus;
        switch (status == null ? "" : status) {
            case "ACCEPTED":  required = "REQUESTED"; jobStatus = "ASSIGNED";  break;
            case "REJECTED":  required = "REQUESTED"; jobStatus = "PENDING";   break;
            case "STARTED":   required = "ACCEPTED";  jobStatus = "ONGOING";   break;
            case "COMPLETED": required = "STARTED";   jobStatus = "COMPLETED"; break;
            default:
                fail(response, "Invalid status");
                return;
        }

        int customerId;
        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT customer_id FROM jobs WHERE id = ? AND status <> 'CANCELLED' FOR UPDATE")) {
                    ps.setInt(1, jobId);
                    try (ResultSet rs = ps.executeQuery()) {
                        customerId = rs.next() ? rs.getInt("customer_id") : -1;
                    }
                }

                int changed = 0;
                if (customerId != -1) {
                    try (PreparedStatement ps = con.prepareStatement(
                            "UPDATE job_assignments SET status = ? "
                            + "WHERE job_id = ? AND worker_id = ? AND status = ?")) {
                        ps.setString(1, status);
                        ps.setInt(2, jobId);
                        ps.setInt(3, workerId);
                        ps.setString(4, required);
                        changed = ps.executeUpdate();
                    }
                }
                if (changed == 0) {
                    con.rollback();
                    fail(response, "This job cannot be updated. Please refresh the page.");
                    return;
                }

                try (PreparedStatement ps = con.prepareStatement("UPDATE jobs SET status = ? WHERE id = ?")) {
                    ps.setString(1, jobStatus);
                    ps.setInt(2, jobId);
                    ps.executeUpdate();
                }
                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            }
        }

        if ("ACCEPTED".equals(status)) {
            notifyUser(customerId, "JOB_ACCEPTED",
                    "Your booking (Job ID: " + jobId + ") has been accepted by the worker!");
        } else if ("REJECTED".equals(status)) {
            notifyUser(customerId, "JOB_REJECTED",
                    "Your booking (Job ID: " + jobId + ") was rejected. Please book another worker.");
        } else if ("COMPLETED".equals(status)) {
            notifyUser(customerId, "JOB_COMPLETED",
                    "Job ID: " + jobId + " completed! Please pay the worker.");
        }
        response.getWriter().write("{\"success\": true}");
    }

    private boolean exists(Connection con, String sql, int... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setInt(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void update(Connection con, String sql, int... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setInt(i + 1, params[i]);
            ps.executeUpdate();
        }
    }

    /** A failed notification must not undo a booking that is already saved. */
    private void notifyUser(int userId, String type, String message) {
        try {
            new NotificationDAO().sendNotification(userId, message);
            NotificationSocket.sendNotification(userId,
                    "{\"type\":\"" + type + "\",\"message\":\"" + message + "\"}");
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void fail(HttpServletResponse response, String message) throws IOException {
        response.getWriter().write("{\"success\": false, \"message\": \"" + message + "\"}");
    }
}