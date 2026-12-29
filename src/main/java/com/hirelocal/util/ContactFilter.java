package com.hirelocal.util;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Anti-bypass: spots phone numbers, emails and off-app payment/contact talk in chat messages.
 * Returns a reason code, or null when the message is clean.
 */
public final class ContactFilter {

    private ContactFilter() {}

    // 10+ digits, even when split by spaces, dots, dashes, brackets ("98 76-54 3210")
    private static final Pattern DIGIT_CHAIN = Pattern.compile("(?:\\d[\\s.\\-_,()/+]*){10,}");
    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+\\s*(?:@|\\(at\\)|\\[at\\])\\s*[\\w-]+\\s*(?:\\.|\\(dot\\))\\s*[a-z]{2,}");
    private static final Pattern OFF_PLATFORM = Pattern.compile(
            "whats\\s*app|watsapp|whatsap|telegram|instagram|insta\\s*id|snapchat|gpay|google\\s*pay|phone\\s*pe|phonepe|paytm|\\bupi\\b|"
          + "outside\\s+(the\\s+)?app|direct\\s+(pay|payment)|call\\s+me|my\\s+number|number\\s+(de|do|dena|dijiye|bhej)");

    // spelled-out digits: "nine eight seven ..." / "nau aath saat ..."
    private static final String[][] WORDS = {
        {"zero", "0"}, {"shunya", "0"}, {"one", "1"}, {"ek", "1"}, {"two", "2"}, {"teen", "3"}, {"three", "3"},
        {"four", "4"}, {"paanch", "5"}, {"panch", "5"}, {"five", "5"}, {"six", "6"}, {"seven", "7"}, {"saat", "7"},
        {"eight", "8"}, {"aath", "8"}, {"nine", "9"}, {"nau", "9"}
    };

    public static String detect(String text) {
        if (text == null) return null;
        String t = text.toLowerCase(Locale.ROOT);

        String digits = t;
        for (String[] w : WORDS) {
            digits = digits.replaceAll("\\b" + w[0] + "\\b", w[1]);
        }

        if (DIGIT_CHAIN.matcher(digits).find()) return "PHONE";
        if (EMAIL.matcher(t).find()) return "EMAIL";
        if (OFF_PLATFORM.matcher(t).find()) return "OFFPLATFORM";
        return null;
    }
}