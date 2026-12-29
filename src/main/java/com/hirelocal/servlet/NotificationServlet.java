package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

@WebServlet("/NotificationServlet")
public class NotificationServlet extends HttpServlet {

    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int userId = (int) session.getAttribute("userId");

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT id, message, is_read, created_at FROM notifications WHERE user_id = ? ORDER BY created_at DESC LIMIT 10";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, userId);
            ResultSet rs = ps.executeQuery();

            List<Map<String, Object>> notifications = new ArrayList<>();
            int unreadCount = 0;

            while (rs.next()) {
                Map<String, Object> notif = new HashMap<>();
                notif.put("id", rs.getInt("id"));
                notif.put("message", rs.getString("message"));
                notif.put("isRead", rs.getBoolean("is_read"));
                notif.put("createdAt", rs.getString("created_at"));
                notifications.add(notif);
                if (!rs.getBoolean("is_read")) unreadCount++;
            }

            Map<String, Object> result = new HashMap<>();
            result.put("notifications", notifications);
            result.put("unreadCount", unreadCount);
            response.getWriter().write(new Gson().toJson(result));

        } catch (Exception e) {
            response.getWriter().write("{\"error\": \"Failed to load notifications\"}");
        }
    }

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        HttpSession session = request.getSession(false);
        int userId = (int) session.getAttribute("userId");

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "UPDATE notifications SET is_read = true WHERE user_id = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, userId);
            ps.executeUpdate();
            response.getWriter().write("{\"success\": true}");
        } catch (Exception e) {
            response.getWriter().write("{\"success\": false}");
        }
    }
}