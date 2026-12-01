package com.example.grokbot.common.error;

/** An agent runtime / sandbox / infrastructure failure. */
public class RuntimeExecutionException extends PlatformException {

    public RuntimeExecutionException(String message) {
        super("RUNTIME_ERROR", message);
    }

    public RuntimeExecutionException(String message, Throwable cause) {
        super("RUNTIME_ERROR", message, java.util.Map.of(), cause);
    }
}
