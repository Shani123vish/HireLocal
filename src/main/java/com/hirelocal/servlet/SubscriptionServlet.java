package com.hirelocal.servlet;

import com.google.gson.Gson;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.util.Auth;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Worker "Featured" subscription: Rs.199 for 30 days, paid from the wallet.
 * Featured workers are shown first (with a badge) in customer search results.
 *
 * POST status      -> price, days, active, expiresAt
 * POST subscribe   -> deducts the price from the wallet and starts / extends the subscription
 */
@WebServlet("/SubscriptionServlet")
public class SubscriptionServlet extends HttpServlet {

    private static final BigDecimal PRICE = new BigDecimal("199.00");
    private static final int DAYS = 30;
    private static final Gson gson = new Gson();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json");
        resp.setCharacterEncoding("UTF-8");

        Integer me = Auth.userId(req);
        if (me == null || !"WORKER".equals(Auth.role(req))) {
            resp.setStatus(HttpServletResponse.SC_FORBIDDEN);
            error(resp, "Only workers can subscribe");
            return;
        }

        try {
            String action = req.getParameter("action");
            if ("status".equals(action)) {
                status(resp, me);
            } else if ("subscribe".equals(action)) {
                subscribe(resp, me);
            } else {
                error(resp, "Invalid action");
            }
        } catch (Exception e) {
            e.printStackTrace();
            error(resp, "Something went wrong. Please try again.");
        }
    }

    private Timestamp currentExpiry(Connection con, int workerId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT MAX(expires_at) FROM worker_subscriptions WHERE worker_id = ? AND expires_at > NOW()")) {
            ps.setInt(1, workerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getTimestamp(1) : null;
            }
        }
    }

    private void status(HttpServletResponse resp, int workerId) throws Exception {
        try (Connection con = GigNestDB.getConnection()) {
            Timestamp expiry = currentExpiry(con, workerId);
            Map<String, Object> out = new HashMap<>();
            out.put("success", true);
            out.put("price", PRICE);
            out.put("days", DAYS);
            out.put("active", expiry != null);
            out.put("expiresAt", expiry == null ? null : expiry.toString().substring(0, 16));
            resp.getWriter().write(gson.toJson(out));
        }
    }

    private void subscribe(HttpServletResponse resp, int workerId) throws Exception {
        try (Connection con = GigNestDB.getConnection()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE wallets SET balance = balance - ? WHERE user_id = ? AND balance >= ?")) {
                    ps.setBigDecimal(1, PRICE);
                    ps.setInt(2, workerId);
                    ps.setBigDecimal(3, PRICE);
                    if (ps.executeUpdate() == 0) {
                        con.rollback();
                        error(resp, "Not enough balance. You need \u20B9" + PRICE.toBigInteger() + " in your wallet.");
                        return;
                    }
                }

                // renewing while still active extends from the current expiry
                Timestamp current = currentExpiry(con, workerId);
                LocalDateTime base = (current != null) ? current.toLocalDateTime() : LocalDateTime.now();
                Timestamp newExpiry = Timestamp.valueOf(base.plusDays(DAYS));

                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO worker_subscriptions (worker_id, price, expires_at) VALUES (?, ?, ?)")) {
                    ps.setInt(1, workerId);
                    ps.setBigDecimal(2, PRICE);
                    ps.setTimestamp(3, newExpiry);
                    ps.executeUpdate();
                }

                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO transactions (user_id, type, amount, description) VALUES (?, 'DEBIT', ?, ?)")) {
                    ps.setInt(1, workerId);
                    ps.setBigDecimal(2, PRICE);
                    ps.setString(3, "Featured listing subscription (" + DAYS + " days)");
                    ps.executeUpdate();
                }

                con.commit();

                Map<String, Object> out = new HashMap<>();
                out.put("success", true);
                out.put("message", "You are featured until " + newExpiry.toString().substring(0, 10));
                resp.getWriter().write(gson.toJson(out));

            } catch (Exception e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }
    }

    private void error(HttpServletResponse resp, String message) throws IOException {
        Map<String, Object> out = new HashMap<>();
        out.put("success", false);
        out.put("message", message);
        resp.getWriter().write(gson.toJson(out));
    }
}