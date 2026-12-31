package com.hirelocal.servlet;

import com.hirelocal.dao.JobDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.model.Job;
import com.hirelocal.util.Auth;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;

@WebServlet("/PostJobServlet")
public class PostJobServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");

        Integer customerId = Auth.userId(request);
        if (customerId == null || !"CUSTOMER".equals(Auth.role(request))) {
            response.getWriter().write("{\"success\": false, \"message\": \"Please login as a customer\"}");
            return;
        }

        try {
            int minutes = blockedMinutes(customerId);
            if (minutes > 0) {
                response.getWriter().write("{\"success\": false, \"message\": \"Booking is blocked because of repeated cancellations. Try again after "
                        + minutes + " minutes.\"}");
                return;
            }

            Job job = new Job();
            job.setCustomerId(customerId);
            job.setCategoryId(Integer.parseInt(request.getParameter("categoryId")));
            job.setDescription(request.getParameter("description"));
            job.setAddress(request.getParameter("address"));
            job.setCityId(Integer.parseInt(request.getParameter("cityId")));
            job.setScheduledTime(request.getParameter("scheduledTime"));

            String latParam = request.getParameter("addressLat");
            String lngParam = request.getParameter("addressLng");

            Double lat = (latParam != null && !latParam.isEmpty()) ? Double.parseDouble(latParam) : null;
            Double lng = (lngParam != null && !lngParam.isEmpty()) ? Double.parseDouble(lngParam) : null;

            JobDAO jobDAO = new JobDAO();
            int jobId = jobDAO.saveJobWithLocation(job, lat, lng);

            response.getWriter().write("{\"success\": true, \"jobId\": " + jobId + "}");
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"Job posting failed\"}");
        }
    }

    /** Minutes left on the customer's cancellation ban, 0 if none. */
    private int blockedMinutes(int customerId) throws SQLException {
        String sql = "SELECT CEIL(TIMESTAMPDIFF(SECOND, NOW(), MAX(blocked_until)) / 60) "
                   + "FROM cancellations WHERE customer_id = ? AND blocked_until > NOW()";
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setInt(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
