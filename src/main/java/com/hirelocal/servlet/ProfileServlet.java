package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.*;
import java.sql.*;
import java.util.HashMap;
import java.util.Map;

@WebServlet("/ProfileServlet")
@MultipartConfig(maxFileSize = 5 * 1024 * 1024)
public class ProfileServlet extends HttpServlet {

    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int userId = (int) session.getAttribute("userId");

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT u.id, u.name, u.email, u.phone, u.role, u.profile_photo, c.name AS cityName, " +
                         "wp.skill_category_id, sc.name AS skillName, wp.base_price, wp.service_area, " +
                         "wp.experience_years, wp.rating, wp.total_jobs, wp.is_verified " +
                         "FROM users u " +
                         "LEFT JOIN cities c ON u.city_id = c.id " +
                         "LEFT JOIN worker_profiles wp ON u.id = wp.user_id " +
                         "LEFT JOIN service_categories sc ON wp.skill_category_id = sc.id " +
                         "WHERE u.id = ?";

            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, userId);
            ResultSet rs = ps.executeQuery();

            if (rs.next()) {
                Map<String, Object> result = new HashMap<>();
                result.put("id", rs.getInt("id"));
                result.put("name", rs.getString("name"));
                result.put("email", rs.getString("email"));
                result.put("phone", rs.getString("phone"));
                result.put("role", rs.getString("role"));
                result.put("profilePhoto", rs.getString("profile_photo"));
                result.put("cityName", rs.getString("cityName"));
                result.put("skillName", rs.getString("skillName"));
                result.put("basePrice", rs.getObject("base_price"));
                result.put("serviceArea", rs.getString("service_area"));
                result.put("experienceYears", rs.getObject("experience_years"));
                result.put("rating", rs.getObject("rating"));
                result.put("totalJobs", rs.getObject("total_jobs"));
                result.put("isVerified", rs.getObject("is_verified"));
                response.getWriter().write(new Gson().toJson(result));
            }
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"error\": \"Failed to load profile\"}");
        }
    }

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int userId = (int) session.getAttribute("userId");

        try {
            String photoPath = null;
            Part filePart = request.getPart("photo");

            if (filePart != null && filePart.getSize() > 0) {
                String originalName = filePart.getSubmittedFileName();
                String ext = originalName.substring(originalName.lastIndexOf(".")).toLowerCase();

                if (!ext.equals(".jpg") && !ext.equals(".jpeg") && !ext.equals(".png")) {
                    response.getWriter().write("{\"success\": false, \"message\": \"Only JPG and PNG allowed\"}");
                    return;
                }

                String fileName = "profile_" + userId + "_" + System.currentTimeMillis() + ext;
                String uploadDir = getServletContext().getRealPath("/uploads/profiles/");
                new File(uploadDir).mkdirs();
                filePart.write(uploadDir + File.separator + fileName);
                photoPath = "/uploads/profiles/" + fileName;
            }

            try (Connection con = GigNestDB.getConnection()) {
                if (photoPath != null) {
                    String sql = "UPDATE users SET profile_photo = ? WHERE id = ?";
                    PreparedStatement ps = con.prepareStatement(sql);
                    ps.setString(1, photoPath);
                    ps.setInt(2, userId);
                    ps.executeUpdate();
                }

                session.setAttribute("profilePhoto", photoPath);
                response.getWriter().write("{\"success\": true, \"photoPath\": \"" + photoPath + "\"}");
            }
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }
} 