package com.bcb.pmb.common;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Request body field extraction helpers. */
public final class Maps {

    private Maps() {
    }

    /** Keeps only whitelisted fields that are actually present in the body (for partial updates). */
    public static Map<String, Object> pick(Map<String, Object> body, List<String> allowed) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (body == null) {
            return out;
        }
        for (String k : allowed) {
            if (body.containsKey(k)) {
                out.put(k, body.get(k));
            }
        }
        return out;
    }

    /** Converts numeric fields to double, treating blanks as zero. */
    public static Map<String, Object> numbers(Map<String, Object> data, List<String> numericFields) {
        for (String f : numericFields) {
            if (data.containsKey(f)) {
                data.put(f, Values.dbl(data.get(f)));
            }
        }
        return data;
    }

    /** Required text field; {@code labelCode} is a message code such as {@code field.task_name}. */
    public static String require(Map<String, Object> body, String key, String labelCode) {
        String v = Values.str(body == null ? null : body.get(key));
        if (v.isEmpty()) {
            throw new ApiException("error.required", 400, I18n.tr(labelCode));
        }
        return v;
    }

    public static List<Long> longs(Object raw) {
        List<Long> out = new ArrayList<>();
        if (raw instanceof List<?> list) {
            for (Object o : list) {
                long v = Values.lng(o);
                if (v > 0) {
                    out.add(v);
                }
            }
        }
        return out;
    }
}
