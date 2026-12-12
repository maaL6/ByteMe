package org.example.service;

public class PasswordHashingBusyException extends RuntimeException {
    public PasswordHashingBusyException(String message) {
        super(message);
    }

    public PasswordHashingBusyException(String message, Throwable cause) {
        super(message, cause);
    }
}
