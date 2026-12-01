package com.example.grokbot.common.error;

/** The aggregate is in a state that conflicts with the requested operation (CAS failure). */
public class ConflictException extends PlatformException {

    public ConflictException(String message) {
        super("CONFLICT", message);
    }
}
