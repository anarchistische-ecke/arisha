package ru.vzljot.platform.common;

import java.net.URI;
import java.util.List;
import java.util.UUID;

public record ApiProblem(
        URI type,
        String title,
        int status,
        String detail,
        String code,
        List<FieldError> fieldErrors,
        UUID correlationId,
        Object currentResource,
        Object suggestedExport) {

    public ApiProblem(URI type, String title, int status, String detail, String code,
                      List<FieldError> fieldErrors, UUID correlationId, Object currentResource) {
        this(type, title, status, detail, code, fieldErrors, correlationId, currentResource, null);
    }

    public record FieldError(String field, String code, String message) {}
}
