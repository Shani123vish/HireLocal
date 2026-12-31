package com.hirelocal.util;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import javax.mail.MessagingException;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

public class EmailUtil {

    private static final String FROM_EMAIL = "smart123shani@gmail.com";
    private static final String API_KEY = System.getenv("BREVO_API_KEY");

    public static void sendOtp(String toEmail, String otp) throws MessagingException {
        if (API_KEY == null || API_KEY.isEmpty()) {
            throw new MessagingException("Email service is not configured");
        }

        JsonObject sender = new JsonObject();
        sender.addProperty("name", "HireLocal");
        sender.addProperty("email", FROM_EMAIL);

        JsonObject to = new JsonObject();
        to.addProperty("email", toEmail);
        JsonArray toList = new JsonArray();
        toList.add(to);

        JsonObject body = new JsonObject();
        body.add("sender", sender);
        body.add("to", toList);
        body.addProperty("subject", "HireLocal - Password Reset OTP");
        body.addProperty("textContent", "Your OTP for password reset is: " + otp
                + "\n\nThis OTP is valid for 5 minutes.\n\nTeam HireLocal");

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://api.brevo.com/v3/smtp/email"))
                .timeout(Duration.ofSeconds(15))
                .header("api-key", API_KEY.trim())
                .header("content-type", "application/json")
                .header("accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(new Gson().toJson(body)))
                .build();

        try {
            HttpResponse<String> response = HttpClient.newHttpClient()
                    .send(request, HttpResponse.BodyHandlers.ofString());

            if (response.statusCode() >= 300) {
                System.out.println("Brevo error " + response.statusCode() + ": " + response.body());
                throw new MessagingException("Brevo " + response.statusCode() + ": " + response.body());
            }
        } catch (MessagingException e) {
            throw e;
        } catch (Exception e) {
            e.printStackTrace();
            throw new MessagingException("Error: " + e);
        }
    }
}