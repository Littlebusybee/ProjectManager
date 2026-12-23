package com.bcb.pmb.common;

/**
 * Business exception: turned into {@code {"error": "..."}} by the global handler.
 *
 * <p>The message carries a bundle code (for example {@code error.project_not_found})
 * plus optional arguments, so the same failure is reported in the caller's language.
 * A plain sentence that is not a known code is passed through unchanged.
 */
public class ApiException extends RuntimeException {

    private final int status;
    private final String code;
    private final Object[] args;

    public ApiException(String code) {
        this(code, 400);
    }

    public ApiException(String code, int status) {
        this(code, status, new Object[0]);
    }

    public ApiException(String code, int status, Object... args) {
        super(code);
        this.status = status;
        this.code = code;
        this.args = args == null ? new Object[0] : args;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Object[] getArgs() {
        return args;
    }
}
