package com.algorecall.exception;

/**
 * 404 Not Found — the requested resource does not exist. The message is safe to show to the user.
 */
public class NotFoundException extends RuntimeException {

    public NotFoundException(String message) {
        super(message);
    }
}
