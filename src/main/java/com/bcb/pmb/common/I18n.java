package com.bcb.pmb.common;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Enumeration;
import java.util.Locale;

/**
 * Message resolution for API responses.
 *
 * <p>The request locale comes from the {@code Accept-Language} header. English is the
 * base bundle ({@code messages.properties}) and Chinese is {@code messages_zh.properties}.
 * A request that sends no {@code Accept-Language} header is English, even when the server
 * JVM itself runs under a Chinese locale — that is why the header is inspected here instead
 * of trusting {@code request.getLocale()}, which would fall back to the JVM default.
 */
@Component
public class I18n {

    /** Messy but deliberate: static helpers (Maps, validators) need the same bundle. */
    private static volatile MessageSource source;

    private final MessageSource messages;

    public I18n(MessageSource messages) {
        this.messages = messages;
        source = messages;
    }

    /** Static variant for call sites that cannot be injected. Returns the code when unavailable. */
    public static String tr(String code, Object... args) {
        MessageSource s = source;
        if (s == null || code == null || code.isEmpty()) {
            return code == null ? "" : code;
        }
        try {
            return s.getMessage(code, args, code, locale());
        } catch (RuntimeException e) {
            return code;
        }
    }

    /** Locale of the current request; English outside a request (startup, background work). */
    public static Locale locale() {
        ServletRequestAttributes attrs =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return Locale.ENGLISH;
        }
        HttpServletRequest request = attrs.getRequest();
        String header = request.getHeader("Accept-Language");
        if (header == null || header.isBlank()) {
            return Locale.ENGLISH;
        }
        Enumeration<Locale> locales = request.getLocales();
        if (!locales.hasMoreElements()) {
            return Locale.ENGLISH;
        }
        return "zh".equalsIgnoreCase(locales.nextElement().getLanguage())
                ? Locale.SIMPLIFIED_CHINESE
                : Locale.ENGLISH;
    }

    /** Resolve a code for the current request locale. Unknown codes are returned untouched. */
    public String msg(String code, Object... args) {
        return msg(code, locale(), args);
    }

    public String msg(String code, Locale locale, Object... args) {
        if (code == null || code.isEmpty()) {
            return "";
        }
        try {
            return messages.getMessage(code, args, code, locale);
        } catch (RuntimeException e) {
            return code;
        }
    }
}
