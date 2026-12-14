package com.algorecall.exception;

/**
 * 400 Bad Request — an intended, client-caused business-rule violation. The message is safe to show to the user.
 */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
