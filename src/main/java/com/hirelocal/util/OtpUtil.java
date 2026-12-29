package com.hirelocal.util;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

public class OtpUtil {

    private static Map<String, String> otpStore = new HashMap<>();
    private static Map<String, Long> otpExpiry = new HashMap<>();

    public static String generateOtp(String email) {
        String otp = String.valueOf(100000 + new Random().nextInt(900000));
        otpStore.put(email, otp);
        otpExpiry.put(email, System.currentTimeMillis() + 5 * 60 * 1000);
        return otp;
    }

    public static boolean verifyOtp(String email, String otp) {
        if (!otpStore.containsKey(email)) return false;
        if (System.currentTimeMillis() > otpExpiry.get(email)) {
            otpStore.remove(email);
            otpExpiry.remove(email);
            return false;
        }
        return otpStore.get(email).equals(otp);
    }

    public static void clearOtp(String email) {
        otpStore.remove(email);
        otpExpiry.remove(email);
    }
}