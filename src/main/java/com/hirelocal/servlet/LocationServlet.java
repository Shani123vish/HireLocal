package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

@WebServlet("/LocationServlet")
public class LocationServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int workerId = (int) session.getAttribute("userId");

        String lat = request.getParameter("lat");
        String lng = request.getParameter("lng");
        int jobId = Integer.parseInt(request.getParameter("jobId"));

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "UPDATE job_assignments SET worker_lat = ?, worker_lng = ?, last_location_update = NOW() WHERE job_id = ? AND worker_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setDouble(1, Double.parseDouble(lat));
            ps.setDouble(2, Double.parseDouble(lng));
            ps.setInt(3, jobId);
            ps.setInt(4, workerId);
            ps.executeUpdate();

            response.getWriter().write("{\"success\": true}");
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }

    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        int jobId = Integer.parseInt(request.getParameter("jobId"));

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT worker_lat, worker_lng, last_location_update FROM job_assignments WHERE job_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, jobId);
            ResultSet rs = ps.executeQuery();

            if (rs.next() && rs.getObject("worker_lat") != null) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("lat", rs.getDouble("worker_lat"));
                result.put("lng", rs.getDouble("worker_lng"));
                result.put("lastUpdate", rs.getString("last_location_update"));
                response.getWriter().write(new Gson().toJson(result));
            } else {
                response.getWriter().write("{\"success\": false, \"message\": \"Location not available\"}");
            }
        } catch (Exception e) {
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }
}