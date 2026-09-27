package ru.vzljot.platform.common;

import org.springframework.http.HttpStatus;

public final class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Object suggestedExport;

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, null);
    }

    public ApiException(HttpStatus status, String code, String message, Object suggestedExport) {
        super(message);
        this.status = status;
        this.code = code;
        this.suggestedExport = suggestedExport;
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Object suggestedExport() { return suggestedExport; }
}
