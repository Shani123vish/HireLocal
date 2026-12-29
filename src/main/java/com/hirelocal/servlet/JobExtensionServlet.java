package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.*;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

@WebServlet("/JobExtensionServlet")
@MultipartConfig(maxFileSize = 5 * 1024 * 1024)
public class JobExtensionServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        String action = request.getParameter("action");

        try {
            if ("requestExtension".equals(action)) {
                requestExtension(request, response);
            } else if ("approveExtension".equals(action)) {
                approveExtension(request, response);
            } else if ("getExtensionDetails".equals(action)) {
                getExtensionDetails(request, response);
            }
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }

    private void requestExtension(HttpServletRequest request, HttpServletResponse response) throws Exception {
        HttpSession session = request.getSession(false);
        int workerId = (int) session.getAttribute("userId");

        int jobId = Integer.parseInt(request.getParameter("jobId"));
        String reason = request.getParameter("reason");
        String estimatedTime = request.getParameter("estimatedTime");
        String photoPath = null;

        Part filePart = request.getPart("photo");
        if (filePart != null && filePart.getSize() > 0) {
            String originalName = filePart.getSubmittedFileName();
            String ext = originalName.substring(originalName.lastIndexOf(".")).toLowerCase();
            String fileName = "ext_" + jobId + "_" + System.currentTimeMillis() + ext;
            String uploadDir = getServletContext().getRealPath("/uploads/extensions/");
            new File(uploadDir).mkdirs();
            filePart.write(uploadDir + File.separator + fileName);
            photoPath = "/uploads/extensions/" + fileName;
        }

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "UPDATE job_assignments SET extension_reason = ?, extension_photo = ?, estimated_completion = ?, extension_status = 'REQUESTED' WHERE job_id = ? AND worker_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setString(1, reason);
            ps.setString(2, photoPath);
            ps.setString(3, estimatedTime);
            ps.setInt(4, jobId);
            ps.setInt(5, workerId);
            ps.executeUpdate();

            String customerSql = "SELECT customer_id FROM jobs WHERE id = ?";
            PreparedStatement custPs = con.prepareStatement(customerSql);
            custPs.setInt(1, jobId);
            ResultSet rs = custPs.executeQuery();

            if (rs.next()) {
                int customerId = rs.getInt("customer_id");
                String notifMsg = "Worker needs more time for Job #" + jobId + ". Reason: " + reason + ". Estimated time: " + estimatedTime;
                NotificationDAO notificationDAO = new NotificationDAO();
                notificationDAO.sendNotification(customerId, notifMsg);
                NotificationSocket.sendNotification(customerId, "{\"type\":\"EXTENSION_REQUESTED\",\"message\":\"" + notifMsg + "\",\"jobId\":" + jobId + "}");
            }
        }

        response.getWriter().write("{\"success\": true, \"message\": \"Extension request sent to customer\"}");
    }

    private void approveExtension(HttpServletRequest request, HttpServletResponse response) throws Exception {
        int jobId = Integer.parseInt(request.getParameter("jobId"));
        String decision = request.getParameter("decision");

        try (Connection con = GigNestDB.getConnection()) {
            String status = "approved".equals(decision) ? "APPROVED" : "NONE";
            String sql = "UPDATE job_assignments SET extension_status = ? WHERE job_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setString(1, status);
            ps.setInt(2, jobId);
            ps.executeUpdate();

            String workerSql = "SELECT worker_id FROM job_assignments WHERE job_id = ?";
            PreparedStatement workerPs = con.prepareStatement(workerSql);
            workerPs.setInt(1, jobId);
            ResultSet rs = workerPs.executeQuery();

            if (rs.next()) {
                int workerId = rs.getInt("worker_id");
                String msg = "approved".equals(decision)
                        ? "Customer approved your extension for Job #" + jobId + ". You can proceed!"
                        : "Customer rejected extension for Job #" + jobId + ". Please complete the job.";
                NotificationDAO notificationDAO = new NotificationDAO();
                notificationDAO.sendNotification(workerId, msg);
                NotificationSocket.sendNotification(workerId, "{\"type\":\"EXTENSION_RESPONSE\",\"message\":\"" + msg + "\",\"decision\":\"" + decision + "\"}");
            }
        }

        response.getWriter().write("{\"success\": true}");
    }

    private void getExtensionDetails(HttpServletRequest request, HttpServletResponse response) throws Exception {
        int jobId = Integer.parseInt(request.getParameter("jobId"));

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT extension_reason, extension_photo, estimated_completion, extension_status FROM job_assignments WHERE job_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, jobId);
            ResultSet rs = ps.executeQuery();

            if (rs.next()) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("reason", rs.getString("extension_reason"));
                result.put("photo", rs.getString("extension_photo"));
                result.put("estimatedTime", rs.getString("estimated_completion"));
                result.put("status", rs.getString("extension_status"));
                response.getWriter().write(new Gson().toJson(result));
            }
        }
    }
}