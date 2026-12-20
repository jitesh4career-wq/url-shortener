package com.example.urlshortener.domain;

import java.io.Serializable;
import java.util.List;

/** An error that is returned to the client as a problem detail. Messages never contain submitted values. */
public class ApiException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final String type;
    private final String title;
    private final List<FieldError> errors;

    public ApiException(int status, String type, String title, String detail, List<FieldError> errors) {
        super(detail);
        this.status = status;
        this.type = type;
        this.title = title;
        this.errors = List.copyOf(errors);
    }

    /** One invalid field. */
    public record FieldError(String field, String message) implements Serializable {
    }

    public static ApiException notFound() {
        return new ApiException(404, "not-found", "Not found", "The link was not found.", List.of());
    }

    public static ApiException gone() {
        return new ApiException(410, "gone", "Link deleted", "The link has been deleted.", List.of());
    }

    public static ApiException aliasTaken() {
        return new ApiException(409, "alias-taken", "Alias not available", "The alias is not available.", List.of());
    }

    public static ApiException unavailable(String detail) {
        return new ApiException(503, "unavailable", "Service unavailable", detail, List.of());
    }

    public static ApiException rateLimited(String detail) {
        return new ApiException(429, "rate-limited", "Too many requests", detail, List.of());
    }

    public static ApiException validation(List<FieldError> errors) {
        return new ApiException(400, "validation", "Invalid request", "The request is not valid.", errors);
    }

    public static ApiException tooLarge() {
        return new ApiException(413, "payload-too-large", "Payload too large", "The request body is too large.", List.of());
    }

    public int status() {
        return status;
    }

    public String type() {
        return type;
    }

    public String title() {
        return title;
    }

    public List<FieldError> errors() {
        return List.copyOf(errors);
    }
}
