package com.hirelocal.servlet;

import com.hirelocal.dao.BookingDAO;
import com.hirelocal.dao.JobDAO;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;

@WebServlet("/BookingServlet")
public class BookingServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        String action = request.getParameter("action");

        try {
            BookingDAO bookingDAO = new BookingDAO();
            JobDAO jobDAO = new JobDAO();
            NotificationDAO notificationDAO = new NotificationDAO();

            if ("assign".equals(action)) {
                int jobId = Integer.parseInt(request.getParameter("jobId"));
                int workerId = Integer.parseInt(request.getParameter("workerId"));

                bookingDAO.assignWorker(jobId, workerId);
                jobDAO.updateJobStatus(jobId, "ASSIGNED");

                String notifMsg = "New job request received! Job ID: " + jobId;
                notificationDAO.sendNotification(workerId, notifMsg);
                NotificationSocket.sendNotification(workerId, "{\"type\":\"NEW_JOB\",\"message\":\"" + notifMsg + "\"}");

            } else if ("updateStatus".equals(action)) {
                int assignmentId = Integer.parseInt(request.getParameter("jobId"));
                String status = request.getParameter("status");

                int jobId = getJobIdByAssignment(assignmentId);
                if (jobId == -1) {
                    jobId = assignmentId;
                }

                bookingDAO.updateAssignmentStatus(jobId, status);
                jobDAO.updateJobStatus(jobId, mapToJobStatus(status));

                int customerId = getCustomerIdByJob(jobId);

                if ("ACCEPTED".equals(status) && customerId != -1) {
                    String msg = "Your booking (Job ID: " + jobId + ") has been accepted by the worker!";
                    notificationDAO.sendNotification(customerId, msg);
                    NotificationSocket.sendNotification(customerId, "{\"type\":\"JOB_ACCEPTED\",\"message\":\"" + msg + "\"}");

                } else if ("REJECTED".equals(status) && customerId != -1) {
                    String msg = "Your booking (Job ID: " + jobId + ") was rejected. Please book another worker.";
                    notificationDAO.sendNotification(customerId, msg);
                    NotificationSocket.sendNotification(customerId, "{\"type\":\"JOB_REJECTED\",\"message\":\"" + msg + "\"}");

                } else if ("COMPLETED".equals(status) && customerId != -1) {
                    String msg = "Job ID: " + jobId + " completed! Please pay the worker.";
                    notificationDAO.sendNotification(customerId, msg);
                    NotificationSocket.sendNotification(customerId, "{\"type\":\"JOB_COMPLETED\",\"message\":\"" + msg + "\"}");
                }
            }

            response.getWriter().write("{\"success\": true}");
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }

    private int getJobIdByAssignment(int assignmentId) throws SQLException {
        String sql = "SELECT job_id FROM job_assignments WHERE id = ?";
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, assignmentId);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return rs.getInt("job_id");
        }
        return -1;
    }

    private int getCustomerIdByJob(int jobId) throws SQLException {
        String sql = "SELECT customer_id FROM jobs WHERE id = ?";
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, jobId);
            ResultSet rs = ps.executeQuery();
            if (rs.next()) return rs.getInt("customer_id");
        }
        return -1;
    }

    private String mapToJobStatus(String assignmentStatus) {
        switch (assignmentStatus) {
            case "ACCEPTED": return "ASSIGNED";
            case "STARTED": return "ONGOING";
            case "COMPLETED": return "COMPLETED";
            default: return "PENDING";
        }
    }
}