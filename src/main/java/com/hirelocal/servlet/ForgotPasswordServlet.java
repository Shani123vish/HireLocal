package com.hirelocal.servlet;

import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.EmailUtil;
import com.hirelocal.util.OtpUtil;
import com.hirelocal.util.PasswordUtil;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;

@WebServlet("/ForgotPasswordServlet")
public class ForgotPasswordServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        String action = request.getParameter("action");

        try {
            if ("sendOtp".equals(action)) {
                sendOtp(request, response);
            } else if ("verifyOtp".equals(action)) {
                verifyOtp(request, response);
            } else if ("resetPassword".equals(action)) {
                resetPassword(request, response);
            }
        } catch (Exception e) {
            e.printStackTrace();
            response.getWriter().write("{\"success\": false, \"message\": \"" + e.getMessage() + "\"}");
        }
    }

    private void sendOtp(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String email = request.getParameter("email");

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "SELECT id FROM users WHERE email = ? AND is_active = true";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setString(1, email);
            ResultSet rs = ps.executeQuery();

            if (!rs.next()) {
                response.getWriter().write("{\"success\": false, \"message\": \"Email not registered\"}");
                return;
            }
        }

        String otp = OtpUtil.generateOtp(email);
        EmailUtil.sendOtp(email, otp);
        response.getWriter().write("{\"success\": true, \"message\": \"OTP sent to your email\"}");
    }

    private void verifyOtp(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String email = request.getParameter("email");
        String otp = request.getParameter("otp");

        if (OtpUtil.verifyOtp(email, otp)) {
            response.getWriter().write("{\"success\": true, \"message\": \"OTP verified\"}");
        } else {
            response.getWriter().write("{\"success\": false, \"message\": \"Invalid or expired OTP\"}");
        }
    }

    private void resetPassword(HttpServletRequest request, HttpServletResponse response) throws Exception {
        String email = request.getParameter("email");
        String otp = request.getParameter("otp");
        String newPassword = request.getParameter("newPassword");

        if (!OtpUtil.verifyOtp(email, otp)) {
            response.getWriter().write("{\"success\": false, \"message\": \"OTP expired. Please try again\"}");
            return;
        }

        String hashedPassword = PasswordUtil.encode(newPassword);

        try (Connection con = GigNestDB.getConnection()) {
            String sql = "UPDATE users SET password = ? WHERE email = ?";
            PreparedStatement ps = con.prepareStatement(sql);
            ps.setString(1, hashedPassword);
            ps.setString(2, email);
            ps.executeUpdate();
        }

        OtpUtil.clearOtp(email);
        response.getWriter().write("{\"success\": true, \"message\": \"Password reset successfully\"}");
    }
}