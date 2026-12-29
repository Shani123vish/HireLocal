package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

@WebServlet("/AdminDashboardServlet")
public class AdminDashboardServlet extends HttpServlet {

    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        try (Connection con = GigNestDB.getConnection()) {
            Map<String, Object> result = new HashMap<>();

            ResultSet rs1 = con.createStatement().executeQuery("SELECT COUNT(*) FROM users WHERE role = 'CUSTOMER'");
            rs1.next();
            result.put("totalUsers", rs1.getInt(1));

            ResultSet rs2 = con.createStatement().executeQuery("SELECT COUNT(*) FROM users WHERE role = 'WORKER'");
            rs2.next();
            result.put("totalWorkers", rs2.getInt(1));

            ResultSet rs3 = con.createStatement().executeQuery("SELECT COUNT(*) FROM worker_profiles WHERE is_verified = false");
            rs3.next();
            result.put("pendingVerify", rs3.getInt(1));

            ResultSet rs4 = con.createStatement().executeQuery("SELECT IFNULL(SUM(commission), 0) FROM escrow WHERE status = 'RELEASED'");
            rs4.next();
            result.put("totalCommission", rs4.getDouble(1));

            String recentJobsSql = "SELECT j.id, sc.name AS categoryName, u.name AS customerName, j.status FROM jobs j JOIN service_categories sc ON j.category_id = sc.id JOIN users u ON j.customer_id = u.id ORDER BY j.created_at DESC LIMIT 5";
            ResultSet jobRs = con.createStatement().executeQuery(recentJobsSql);
            List<Map<String, Object>> recentJobs = new ArrayList<>();
            while (jobRs.next()) {
                Map<String, Object> job = new HashMap<>();
                job.put("categoryName", jobRs.getString("categoryName"));
                job.put("customerName", jobRs.getString("customerName"));
                job.put("status", jobRs.getString("status"));
                recentJobs.add(job);
            }
            result.put("recentJobs", recentJobs);
            String monthlyRevenueSql = "SELECT DATE_FORMAT(MIN(created_at), '%b %Y') AS month, IFNULL(SUM(commission), 0) AS amount FROM escrow WHERE status = 'RELEASED' GROUP BY DATE_FORMAT(created_at, '%Y-%m') ORDER BY DATE_FORMAT(created_at, '%Y-%m') DESC LIMIT 6";
            ResultSet revRs = con.createStatement().executeQuery(monthlyRevenueSql);
            List<Map<String, Object>> monthlyRevenue = new ArrayList<>();
            while (revRs.next()) {
                Map<String, Object> row = new HashMap<>();
                row.put("month", revRs.getString("month"));
                row.put("amount", revRs.getDouble("amount"));
                monthlyRevenue.add(row);
            }
            Collections.reverse(monthlyRevenue);
            result.put("monthlyRevenue", monthlyRevenue);

            String jobStatusSql = "SELECT status, COUNT(*) AS count FROM jobs GROUP BY status";
            ResultSet statusRs = con.createStatement().executeQuery(jobStatusSql);
            List<Map<String, Object>> jobsByStatus = new ArrayList<>();
            while (statusRs.next()) {
                Map<String, Object> row = new HashMap<>();
                row.put("status", statusRs.getString("status"));
                row.put("count", statusRs.getInt("count"));
                jobsByStatus.add(row);
            }
            result.put("jobsByStatus", jobsByStatus);

            String topWorkersSql = "SELECT u.name, wp.rating, wp.total_jobs FROM users u JOIN worker_profiles wp ON u.id = wp.user_id WHERE wp.is_verified = true ORDER BY wp.rating DESC, wp.total_jobs DESC LIMIT 5";
            ResultSet workerRs = con.createStatement().executeQuery(topWorkersSql);
            List<Map<String, Object>> topWorkers = new ArrayList<>();
            while (workerRs.next()) {
                Map<String, Object> row = new HashMap<>();
                row.put("name", workerRs.getString("name"));
                row.put("rating", workerRs.getDouble("rating"));
                row.put("totalJobs", workerRs.getInt("total_jobs"));
                topWorkers.add(row);
            }
            result.put("topWorkers", topWorkers);

            String categorySql = "SELECT sc.name AS category, COUNT(*) AS count FROM jobs j JOIN service_categories sc ON j.category_id = sc.id GROUP BY sc.name ORDER BY count DESC";
            ResultSet catRs = con.createStatement().executeQuery(categorySql);
            List<Map<String, Object>> jobsByCategory = new ArrayList<>();
            while (catRs.next()) {
                Map<String, Object> row = new HashMap<>();
                row.put("category", catRs.getString("category"));
                row.put("count", catRs.getInt("count"));
                jobsByCategory.add(row);
            }
            result.put("jobsByCategory", jobsByCategory);

            response.getWriter().write(new Gson().toJson(result));

        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"error\": \"Dashboard load failed\"}");
        }
    }
}