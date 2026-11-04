package ru.vzljot.platform.common;

import org.springframework.http.HttpStatus;

public final class ApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final Object suggestedExport;
    private Object currentResource;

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
    public Object currentResource() { return currentResource; }

    public static ApiException conflict(String code,String message,Object currentResource) {
        var exception=new ApiException(HttpStatus.CONFLICT,code,message);
        exception.currentResource=currentResource;
        return exception;
    }
}
