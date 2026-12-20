package com.example.urlshortener.api;

import com.example.urlshortener.domain.ApiException;
import java.net.URI;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Maps every exception to an RFC 9457 problem detail without internal details. */
@RestControllerAdvice(basePackages = "com.example.urlshortener.api")
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ProblemDetail> handleApi(ApiException e) {
        ProblemDetail problem = problem(e.status(), e.type(), e.title(), e.getMessage());
        if (!e.errors().isEmpty()) {
            List<Map<String, String>> errors = e.errors().stream()
                    .map(error -> Map.of("field", error.field(), "message", error.message()))
                    .toList();
            problem.setProperty("errors", errors);
        }
        return ResponseEntity.status(e.status()).body(problem);
    }

    @ExceptionHandler(DataAccessException.class)
    public ResponseEntity<ProblemDetail> handleData(DataAccessException e) {
        LOG.error("Database error: {}", e.getClass().getSimpleName());
        return ResponseEntity.status(503)
                .body(problem(503, "unavailable", "Service unavailable", "The service is temporarily unavailable."));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception e) {
        LOG.error("Unexpected error", e);
        return ResponseEntity.status(500)
                .body(problem(500, "internal-error", "Internal error", "An unexpected error occurred."));
    }

    private static ProblemDetail problem(int status, String type, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatusCode.valueOf(status), detail);
        problem.setType(URI.create("urn:trimme:problem:" + type));
        problem.setTitle(title);
        return problem;
    }
}
