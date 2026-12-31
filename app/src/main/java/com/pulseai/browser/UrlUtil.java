package com.pulseai.browser;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.Locale;

/** Address bar logic. Plain Java so it can be unit tested without a device. */
final class UrlUtil {
    private UrlUtil() {}

    static boolean isWeb(String url) {
        if (url == null) return false;
        String s = url.toLowerCase(Locale.ROOT);
        return s.startsWith("http://") || s.startsWith("https://");
    }

    /** Turns typed text into a web address, or a search when it is not one. */
    static String resolve(String input, String searchPrefix) {
        String s = input.trim();
        if (isWeb(s)) return s;
        if (!s.contains(" ") && s.matches(
                "(?i)(localhost|(\\d{1,3}\\.){3}\\d{1,3}|([\\p{L}\\p{N}-]+\\.)+\\p{L}{2,})(:\\d{1,5})?([/?#].*)?")) {
            return "https://" + s;
        }
        return searchPrefix + encode(s);
    }

    static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;");
    }
}
