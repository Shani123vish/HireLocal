package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

/** Top 3 workers for a category + city. Featured (subscribed) workers come first, then best rated. */
@WebServlet("/AIRecommendServlet")
public class AIRecommendServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");

        String categoryId = request.getParameter("categoryId");
        String cityId = request.getParameter("cityId");
        int me = Optional.ofNullable(Auth.userId(request)).orElse(0);

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT u.id, u.name, wp.rating, wp.base_price, wp.total_jobs, "
                       + "(fs.worker_id IS NOT NULL) AS isFeatured, "
                       + "(SELECT COUNT(*) FROM favorites f WHERE f.customer_id = ? AND f.worker_id = u.id) AS isFav "
                       + "FROM users u JOIN worker_profiles wp ON u.id = wp.user_id "
                       + "LEFT JOIN (SELECT DISTINCT worker_id FROM worker_subscriptions WHERE expires_at > NOW()) fs "
                       + "       ON fs.worker_id = u.id "
                       + "WHERE wp.skill_category_id = ? AND u.city_id = ? "
                       + "AND wp.is_verified = 1 AND wp.is_available = 1 "
                       + "ORDER BY isFeatured DESC, wp.rating DESC, wp.total_jobs DESC LIMIT 10";

            PreparedStatement ps = con.prepareStatement(sql);
            ps.setInt(1, me);
            ps.setInt(2, Integer.parseInt(categoryId));
            ps.setInt(3, Integer.parseInt(cityId));
            ResultSet rs = ps.executeQuery();

            List<Map<String, Object>> workers = new ArrayList<>();
            while (rs.next()) {
                Map<String, Object> w = new HashMap<>();
                w.put("id", rs.getInt("id"));
                w.put("name", rs.getString("name"));
                w.put("rating", rs.getDouble("rating"));
                w.put("base_price", rs.getDouble("base_price"));
                w.put("total_jobs", rs.getInt("total_jobs"));
                w.put("isFeatured", rs.getBoolean("isFeatured"));
                w.put("isFavorite", rs.getInt("isFav") > 0);
                workers.add(w);
            }

            Map<String, Object> result = new HashMap<>();
            result.put("success", true);
            result.put("workers", workers);
            response.getWriter().write(new Gson().toJson(result));

        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"Could not load workers\"}");
        }
    }
}