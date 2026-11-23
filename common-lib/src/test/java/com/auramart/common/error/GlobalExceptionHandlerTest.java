package com.auramart.common.error;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void anUploadOverTheServletLimitIsFileTooLarge() {
        ProblemDetail problem = handler.handleUploadTooLarge(new MaxUploadSizeExceededException(5 * 1024 * 1024));

        assertThat(problem.getStatus()).isEqualTo(HttpStatus.CONTENT_TOO_LARGE.value());
        assertThat(problem.getType()).isEqualTo(URI.create("https://auramart.dev/problems/file-too-large"));
    }

    @Test
    void aMissingMultipartPartIsAValidationErrorNamingThePart() {
        ProblemDetail problem = handler.handleMissingPart(new MissingServletRequestPartException("file"));

        assertThat(problem.getStatus()).isEqualTo(400);
        assertThat(problem.getType()).isEqualTo(URI.create("https://auramart.dev/problems/validation-error"));
        assertThat(problem.getProperties()).containsEntry("errors", Map.of("file", "is required"));
    }
}
