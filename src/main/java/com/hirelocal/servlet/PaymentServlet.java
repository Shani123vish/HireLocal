package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import com.hirelocal.util.CommissionCalc;
import com.hirelocal.websocket.NotificationSocket;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

@WebServlet("/PaymentServlet")
public class PaymentServlet extends HttpServlet {

    protected void doPost(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        String action = request.getParameter("action");

        if (Auth.userId(request) == null) {
            fail(response, "Please login again");
            return;
        }

        try {
            if ("pay".equals(action)) {
                customerPay(request, response);
            } else if ("payCommission".equals(action)) {
                fail(response, "Commission is already deducted from each payment");
            } else if ("getWorkerBalance".equals(action)) {
                getWorkerBalance(request, response);
            }
        } catch (Exception e) {
            e.printStackTrace();
            fail(response, "Payment failed. Please try again");
        }
    }

    private void customerPay(HttpServletRequest request, HttpServletResponse response) throws Exception {
        if (!"CUSTOMER".equals(Auth.role(request))) {
            fail(response, "Only a customer can pay");
            return;
        }
        int customerId = Auth.userId(request);
        int jobId = Integer.parseInt(request.getParameter("jobId"));
        double amount = Double.parseDouble(request.getParameter("amount"));
        if (!Double.isFinite(amount) || amount <= 0 || amount > 100000) {
            fail(response, "Please enter a valid amount");
            return;
        }
        amount = Math.round(amount * 100) / 100.0;

        int workerId;
        double commission;
        double workerEarning;

        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                // the job must belong to this customer (row is locked against double clicks)
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT id FROM jobs WHERE id = ? AND customer_id = ? AND status = 'COMPLETED' FOR UPDATE")) {
                    ps.setInt(1, jobId);
                    ps.setInt(2, customerId);
                    if (!ps.executeQuery().next()) {
                        con.rollback();
                        fail(response, "This job is not completed or is not yours");
                        return;
                    }
                }

                try (PreparedStatement ps = con.prepareStatement("SELECT id FROM escrow WHERE job_id = ?")) {
                    ps.setInt(1, jobId);
                    if (ps.executeQuery().next()) {
                        con.rollback();
                        fail(response, "Payment already done");
                        return;
                    }
                }

                // worker and base price come from the database, not from the browser
                double basePrice;
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT ja.worker_id, wp.base_price FROM job_assignments ja "
                      + "JOIN worker_profiles wp ON wp.user_id = ja.worker_id "
                      + "WHERE ja.job_id = ? AND ja.status = 'COMPLETED' LIMIT 1")) {
                    ps.setInt(1, jobId);
                    ResultSet rs = ps.executeQuery();
                    if (!rs.next()) {
                        con.rollback();
                        fail(response, "No worker has completed this job");
                        return;
                    }
                    workerId = rs.getInt("worker_id");
                    basePrice = rs.getDouble("base_price");
                }

                if (amount < basePrice) {
                    con.rollback();
                    fail(response, "Minimum amount for this worker is Rs. " + basePrice);
                    return;
                }

                commission = Math.round(CommissionCalc.calculate(amount) * 100) / 100.0;
                workerEarning = Math.round((amount - commission) * 100) / 100.0;

                update(con, "INSERT INTO escrow (job_id, customer_id, worker_id, amount, commission, status) "
                          + "VALUES (?, ?, ?, ?, ?, 'RELEASED')",
                        jobId, customerId, workerId, amount, commission);

                if (update(con, "UPDATE wallets SET balance = balance + ? WHERE user_id = ?",
                        workerEarning, workerId) != 1) {
                    throw new SQLException("Worker wallet not found");
                }

                update(con, "UPDATE worker_profiles SET total_earned = total_earned + ? WHERE user_id = ?",
                        workerEarning, workerId);

                update(con, "INSERT INTO transactions (user_id, job_id, type, amount, description) "
                          + "VALUES (?, ?, 'CREDIT', ?, 'Payment received for job')",
                        workerId, jobId, workerEarning);

                con.commit();
            } catch (Exception e) {
                con.rollback();
                throw e;
            }
        }

        try {
            String msg = "Payment received! Rs. " + workerEarning + " credited to your wallet for Job ID: " + jobId;
            new NotificationDAO().sendNotification(workerId, msg);
            NotificationSocket.sendNotification(workerId,
                    "{\"type\":\"PAYMENT_RECEIVED\",\"message\":\"" + msg + "\"}");
        } catch (Exception e) {
            e.printStackTrace(); // payment is already saved
        }

        Map<String, Object> result = new HashMap<>();
        result.put("success", true);
        result.put("workerEarning", workerEarning);
        result.put("commission", commission);
        response.getWriter().write(new Gson().toJson(result));
    }

    private void getWorkerBalance(HttpServletRequest request, HttpServletResponse response) throws Exception {
        try (Connection con = GigNestDB.getConnection();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT w.balance, wp.total_earned, wp.commission_due FROM wallets w "
                   + "JOIN worker_profiles wp ON w.user_id = wp.user_id WHERE w.user_id = ?")) {
            ps.setInt(1, Auth.userId(request));
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                Map<String, Object> result = new HashMap<>();
                result.put("success", true);
                result.put("balance", rs.getDouble("balance"));
                result.put("totalEarned", rs.getDouble("total_earned"));
                result.put("commissionDue", rs.getDouble("commission_due"));
                response.getWriter().write(new Gson().toJson(result));
            } else {
                fail(response, "Worker not found");
            }
        }
    }

    private int update(Connection con, String sql, Object... values) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) ps.setObject(i + 1, values[i]);
            return ps.executeUpdate();
        }
    }

    private void fail(HttpServletResponse response, String message) throws IOException {
        Map<String, Object> result = new HashMap<>();
        result.put("success", false);
        result.put("message", message);
        response.getWriter().write(new Gson().toJson(result));
    }
}