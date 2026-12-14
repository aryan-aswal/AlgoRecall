package com.algorecall.exception;

/**
 * 409 Conflict — the request conflicts with the current state (duplicate, wrong status transition, ...). The message is safe to show to the user.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
