package com.bcb.pmb.common;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** Value helpers: lenient casting, date formatting, string cleanup. */
public final class Values {

    private static final DateTimeFormatter DT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private Values() {
    }

    public static String now() {
        return LocalDateTime.now().format(DT);
    }

    public static String today() {
        return LocalDate.now().toString();
    }

    public static String str(Object v) {
        return v == null ? "" : String.valueOf(v).trim();
    }

    public static String str(Object v, String def) {
        String s = str(v);
        return s.isEmpty() ? def : s;
    }

    public static double dbl(Object v) {
        return dbl(v, 0);
    }

    public static double dbl(Object v, double def) {
        if (v == null) {
            return def;
        }
        if (v instanceof Number) {
            return ((Number) v).doubleValue();
        }
        String s = String.valueOf(v).trim()
                .replace(",", "").replace("¥", "").replace("￥", "").replace("$", "")
                .replace("\u5143", "").replace("CNY", "").replace("USD", "");
        if (s.isEmpty()) {
            return def;
        }
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static int i(Object v, int def) {
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        String s = str(v);
        if (s.isEmpty()) {
            return def;
        }
        try {
            return (int) Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return def;
        }
    }

    public static long lng(Object v) {
        if (v instanceof Number) {
            return ((Number) v).longValue();
        }
        try {
            return Long.parseLong(str(v));
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public static String like(String q) {
        return "%" + (q == null ? "" : q.trim()) + "%";
    }

    /** Parses yyyy-MM-dd (also tolerates yyyy-MM-dd HH:mm:ss); returns null on failure. */
    public static LocalDate date(Object v) {
        String s = str(v);
        if (s.length() < 10) {
            return null;
        }
        try {
            return LocalDate.parse(s.substring(0, 10));
        } catch (Exception e) {
            return null;
        }
    }

    public static LocalDate today0() {
        return LocalDate.now();
    }

    /** Days between b and a; returns 0 when either is null. */
    public static int daysBetween(LocalDate a, LocalDate b) {
        if (a == null || b == null) {
            return 0;
        }
        return (int) java.time.temporal.ChronoUnit.DAYS.between(a, b);
    }

    public static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
