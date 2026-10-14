package com.upscaller.task_service.error;

import org.springframework.http.HttpStatus;

/** Business error rendered as a JSON body by {@link GlobalExceptionHandler}. */
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
