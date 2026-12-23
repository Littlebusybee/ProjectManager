package com.bcb.pmb.config;

import com.bcb.pmb.common.ApiException;
import com.bcb.pmb.common.I18n;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Single error exit: always {"error": "..."}, never leaks stack traces. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final I18n i18n;

    public GlobalExceptionHandler(I18n i18n) {
        this.i18n = i18n;
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> handleApi(ApiException e) {
        String msg = i18n.msg(e.getCode(), e.getArgs());
        if (e.getStatus() >= 500) {
            log.warn("api error {} -> {}", e.getCode(), msg);
        }
        return ResponseEntity.status(e.getStatus()).body(body(msg));
    }

    @ExceptionHandler({DuplicateKeyException.class, DataIntegrityViolationException.class})
    public ResponseEntity<Map<String, Object>> handleDuplicate(Exception e) {
        log.warn("Data integrity error: {}", e.getMessage());
        return ResponseEntity.status(400).body(body(i18n.msg("error.duplicate")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleJson(Exception e) {
        return ResponseEntity.status(400).body(body(i18n.msg("error.bad_json")));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> handleMethod(Exception e) {
        return ResponseEntity.status(405).body(body(i18n.msg("error.method")));
    }

    /** Bad path variables or missing query parameters are client errors, not server faults. */
    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> handleBadParam(Exception e) {
        return ResponseEntity.status(400).body(body(i18n.msg("error.bad_param")));
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(Exception e) {
        return ResponseEntity.status(404).body(body(i18n.msg("error.no_endpoint")));
    }

    /** Unknown paths (including /api/... typos) end as 404, not as a server error. */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNoResource(NoResourceFoundException e) {
        return ResponseEntity.status(404).body(body(i18n.msg("error.no_endpoint")));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> handleOther(Exception e, HttpServletRequest req) {
        log.error("Error while handling {} {}", req.getMethod(), req.getRequestURI(), e);
        return ResponseEntity.status(500).body(body(i18n.msg("error.internal")));
    }

    private Map<String, Object> body(String msg) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", msg);
        return m;
    }
}
