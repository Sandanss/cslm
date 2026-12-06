package com.cslm.exception;

// For an authorization failure that needs its own explanatory message (e.g. "you can't edit
// another team's certificate") - unlike a @PreAuthorize role failure, which throws Spring
// Security's own AccessDeniedException and gets a generic message, this one is meant to be
// read by the user, so GlobalExceptionHandler surfaces its message as-is.
public class ForbiddenException extends RuntimeException {
    public ForbiddenException(String message) {
        super(message);
    }
}
