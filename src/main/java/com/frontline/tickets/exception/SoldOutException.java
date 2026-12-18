package com.frontline.tickets.exception;

public class SoldOutException extends RuntimeException {
    public SoldOutException(String message) { super(message); }
}
