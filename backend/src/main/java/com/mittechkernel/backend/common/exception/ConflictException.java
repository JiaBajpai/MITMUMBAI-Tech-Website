package com.mittechkernel.backend.common.exception;

public class ConflictException extends ApiException {
    public ConflictException(String message) {
        super("CONFLICT", 409, message);
    }
}
