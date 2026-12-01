package com.example.grokbot.common.error;

/** Caller supplied an invalid command/argument. */
public class InvalidRequestException extends PlatformException {

    public InvalidRequestException(String message) {
        super("INVALID_REQUEST", message);
    }
}
