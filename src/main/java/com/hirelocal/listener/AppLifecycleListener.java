package com.hirelocal.listener;

import com.hirelocal.dao.NotificationDAO;
import com.hirelocal.db.GigNestDB;
import com.hirelocal.websocket.NotificationSocket;
import com.mysql.cj.jdbc.AbandonedConnectionCleanupThread;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import java.sql.*;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 1. Every minute: job requests the worker hasn't answered within 10 minutes are auto-rejected,
 *    the job goes back to PENDING and the customer is told to pick someone else.
 * 2. On shutdown/reload: stops the scheduler and unregisters the MySQL driver
 *    (this also removes the "failed to unregister JDBC driver" warnings).
 */
@WebListener
public class AppLifecycleListener implements ServletContextListener {

    private static final int RESPONSE_MINUTES = 10;
    private ScheduledExecutorService scheduler;

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "hirelocal-auto-reject");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::rejectStaleRequests, 1, 1, TimeUnit.MINUTES);
    }

    private void rejectStaleRequests() {
        try (Connection con = GigNestDB.getConnection()) {

            String find = "SELECT ja.id, ja.job_id, ja.worker_id, j.customer_id "
                        + "FROM job_assignments ja JOIN jobs j ON j.id = ja.job_id "
                        + "WHERE ja.status = 'REQUESTED' "
                        + "AND ja.assigned_at < (NOW() - INTERVAL " + RESPONSE_MINUTES + " MINUTE)";

            List<int[]> stale = new ArrayList<>();
            try (PreparedStatement ps = con.prepareStatement(find); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    stale.add(new int[] { rs.getInt("id"), rs.getInt("job_id"),
                                          rs.getInt("worker_id"), rs.getInt("customer_id") });
                }
            }

            NotificationDAO notifications = new NotificationDAO();

            for (int[] row : stale) {
                int assignmentId = row[0], jobId = row[1], workerId = row[2], customerId = row[3];
                int changed;

                // status check in WHERE: if the worker answered a second ago, we leave it alone
                try (PreparedStatement up = con.prepareStatement(
                        "UPDATE job_assignments SET status = 'REJECTED' WHERE id = ? AND status = 'REQUESTED'")) {
                    up.setInt(1, assignmentId);
                    changed = up.executeUpdate();
                }
                if (changed == 0) continue;

                try (PreparedStatement up = con.prepareStatement(
                        "UPDATE jobs SET status = 'PENDING' WHERE id = ? AND status = 'ASSIGNED'")) {
                    up.setInt(1, jobId);
                    up.executeUpdate();
                }

                String forCustomer = "The worker did not respond in " + RESPONSE_MINUTES
                        + " minutes, so your request (Job ID: " + jobId + ") expired. Please pick another worker.";
                String forWorker = "A job request (Job ID: " + jobId + ") expired because it was not answered in "
                        + RESPONSE_MINUTES + " minutes.";

                notifications.sendNotification(customerId, forCustomer);
                notifications.sendNotification(workerId, forWorker);
                NotificationSocket.sendNotification(customerId,
                        "{\"type\":\"JOB_REJECTED\",\"message\":\"" + forCustomer + "\"}");
                NotificationSocket.sendNotification(workerId,
                        "{\"type\":\"JOB_EXPIRED\",\"message\":\"" + forWorker + "\"}");
            }
        } catch (Exception e) {
            // never let an exception cancel the schedule
            e.printStackTrace();
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        if (scheduler != null) scheduler.shutdownNow();

        for (Driver d : Collections.list(DriverManager.getDrivers())) {
            try {
                if (d.getClass().getClassLoader() == getClass().getClassLoader()) {
                    DriverManager.deregisterDriver(d);
                }
            } catch (SQLException e) {
                e.printStackTrace();
            }
        }
        AbandonedConnectionCleanupThread.checkedShutdown();
    }
}