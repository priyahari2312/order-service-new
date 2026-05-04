package com.example.orderservice.exception;

public class InvalidStatusTransitionException extends RuntimeException {

    public InvalidStatusTransitionException(String from, String to) {
        super("Cannot transition order from " + from + " to " + to);
    }
}
