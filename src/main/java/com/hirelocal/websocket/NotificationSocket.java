package com.hirelocal.websocket;

import jakarta.websocket.*;
import jakarta.websocket.server.PathParam;
import jakarta.websocket.server.ServerEndpoint;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;

@ServerEndpoint("/notification/{userId}")
public class NotificationSocket {

    private static ConcurrentHashMap<Integer, Session> userSessions = new ConcurrentHashMap<>();

    @OnOpen
    public void onOpen(Session session, @PathParam("userId") int userId) {
        userSessions.put(userId, session);
        System.out.println("WebSocket opened for user: " + userId);
    }

    @OnClose
    public void onClose(Session session, @PathParam("userId") int userId) {
        userSessions.remove(userId);
        System.out.println("WebSocket closed for user: " + userId);
    }

    @OnError
    public void onError(Session session, Throwable throwable) {
        System.out.println("WebSocket error: " + throwable.getMessage());
    }

    @OnMessage
    public void onMessage(String message, Session session) {
        System.out.println("Message received: " + message);
    }

    public static void sendNotification(int userId, String message) {
        Session session = userSessions.get(userId);
        if (session != null && session.isOpen()) {
            try {
                session.getBasicRemote().sendText(message);
            } catch (IOException e) {
                System.out.println("Failed to send notification: " + e.getMessage());
            }
        }
    }

    /** Push one message to every user who is online right now (used for announcements). */
    public static void broadcast(String message) {
        for (Session session : userSessions.values()) {
            if (session != null && session.isOpen()) {
                try {
                    session.getBasicRemote().sendText(message);
                } catch (IOException e) {
                    System.out.println("Failed to broadcast: " + e.getMessage());
                }
            }
        }
    }
}