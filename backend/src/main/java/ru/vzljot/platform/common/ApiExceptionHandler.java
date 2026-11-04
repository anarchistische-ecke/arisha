package ru.vzljot.platform.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpRequestMethodNotSupportedException;

@RestControllerAdvice
public class ApiExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ApiProblem> handleApi(ApiException exception, HttpServletRequest request) {
        return problem(exception.status(), exception.code(), exception.getMessage(), List.of(), request, exception.suggestedExport(), exception.currentResource());
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    ResponseEntity<ApiProblem> handleParameter(Exception exception, HttpServletRequest request) {
        var field = exception instanceof MissingServletRequestParameterException missing
                ? missing.getParameterName() : ((MethodArgumentTypeMismatchException) exception).getName();
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Проверьте параметры запроса.",
                List.of(new ApiProblem.FieldError(field, "INVALID_VALUE", "Параметр отсутствует или имеет неверный формат.")), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiProblem> handleDenied(AccessDeniedException exception, HttpServletRequest request) {
        return problem(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "Недостаточно прав для выполнения действия.", List.of(), request);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiProblem> handleMethod(HttpRequestMethodNotSupportedException exception,HttpServletRequest request) {
        var response=problem(HttpStatus.METHOD_NOT_ALLOWED,"METHOD_NOT_ALLOWED","Это действие для выбранного объекта недоступно.",List.of(),request);
        var headers=new HttpHeaders();headers.putAll(response.getHeaders());
        if(exception.getSupportedHttpMethods()!=null)headers.setAllow(exception.getSupportedHttpMethods());
        return new ResponseEntity<>(response.getBody(),headers,HttpStatus.METHOD_NOT_ALLOWED);
    }

    @ExceptionHandler({MissingRequestHeaderException.class, HttpMessageNotReadableException.class})
    ResponseEntity<ApiProblem> handleRequest(Exception exception, HttpServletRequest request) {
        var field = exception instanceof MissingRequestHeaderException missing ? missing.getHeaderName() : "body";
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED", "Проверьте тело запроса и обязательные заголовки.",
                List.of(new ApiProblem.FieldError(field, "INVALID_VALUE", "Значение отсутствует или имеет неверный формат.")), request);
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, BindException.class})
    ResponseEntity<ApiProblem> handleValidation(Exception exception, HttpServletRequest request) {
        var errors = exception instanceof MethodArgumentNotValidException invalid
                ? invalid.getBindingResult().getFieldErrors()
                : ((BindException) exception).getBindingResult().getFieldErrors();
        var fields = errors.stream()
                .map(error -> new ApiProblem.FieldError(error.getField(), "INVALID_VALUE", error.getDefaultMessage()))
                .toList();
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                "Проверьте значения полей.", fields, request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ApiProblem> handleConstraint(ConstraintViolationException exception, HttpServletRequest request) {
        var fields = exception.getConstraintViolations().stream()
                .map(error -> new ApiProblem.FieldError(error.getPropertyPath().toString(), "INVALID_VALUE", error.getMessage()))
                .toList();
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                "Проверьте значения полей.", fields, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiProblem> handleUnexpected(Exception exception, HttpServletRequest request) {
        log.error("Unhandled API exception", exception);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "Внутренняя ошибка. Сообщите код обращения администратору.", List.of(), request);
    }

    private ResponseEntity<ApiProblem> problem(HttpStatus status, String code, String detail,
                                                List<ApiProblem.FieldError> fieldErrors,
                                                HttpServletRequest request) {
        return problem(status, code, detail, fieldErrors, request, null);
    }

    private ResponseEntity<ApiProblem> problem(HttpStatus status, String code, String detail,
                                                List<ApiProblem.FieldError> fieldErrors,
                                                HttpServletRequest request, Object suggestedExport) {
        return problem(status,code,detail,fieldErrors,request,suggestedExport,null);
    }

    private ResponseEntity<ApiProblem> problem(HttpStatus status, String code, String detail,
                                                List<ApiProblem.FieldError> fieldErrors,
                                                HttpServletRequest request, Object suggestedExport,Object currentResource) {
        var correlationId = correlationId(request);
        var body = new ApiProblem(
                URI.create("urn:vzljot:problem:" + code.toLowerCase().replace('_', '-')),
                status.getReasonPhrase(), status.value(), detail, code, fieldErrors, correlationId, currentResource, suggestedExport);
        return ResponseEntity.status(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PROBLEM_JSON_VALUE)
                .header("X-Correlation-ID", correlationId.toString())
                .body(body);
    }

    private UUID correlationId(HttpServletRequest request) {
        try {
            return UUID.fromString(request.getHeader("X-Correlation-ID"));
        } catch (RuntimeException ignored) {
            return UUID.randomUUID();
        }
    }
}
