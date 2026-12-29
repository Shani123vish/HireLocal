package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

@WebServlet("/WorkerJobsServlet")
public class WorkerJobsServlet extends HttpServlet {

    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int workerId = (int) session.getAttribute("userId");

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT j.id AS jobId, sc.name AS categoryName, j.description, j.address, " +
                         "j.scheduled_time, j.address_lat, j.address_lng, ja.status, " +
                         "ja.extension_status, ja.estimated_completion " +
                         "FROM job_assignments ja " +
                         "JOIN jobs j ON ja.job_id = j.id " +
                         "JOIN service_categories sc ON j.category_id = sc.id " +
                         "WHERE ja.worker_id = ? ORDER BY ja.assigned_at DESC";

            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, workerId);
            ResultSet rs = ps.executeQuery();

            List<Map<String, Object>> jobs = new ArrayList<>();
            while (rs.next()) {
                Map<String, Object> row = new HashMap<>();
                row.put("jobId", rs.getInt("jobId"));
                row.put("categoryName", rs.getString("categoryName"));
                row.put("description", rs.getString("description"));
                row.put("address", rs.getString("address"));
                row.put("scheduledTime", rs.getString("scheduled_time"));
                row.put("status", rs.getString("status"));
                row.put("addressLat", rs.getObject("address_lat"));
                row.put("addressLng", rs.getObject("address_lng"));
                row.put("extensionStatus", rs.getString("extension_status"));
                row.put("estimatedTime", rs.getString("estimated_completion"));
                jobs.add(row);
            }

            Map<String, Object> result = new HashMap<>();
            result.put("jobs", jobs);
            response.getWriter().write(new Gson().toJson(result));

        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"error\": \"Failed to load jobs\"}");
        }
    }
}