package com.frontline.tickets.exception;

public class ClaimNotCancellableException extends RuntimeException {
    public ClaimNotCancellableException(String message) { super(message); }
}
