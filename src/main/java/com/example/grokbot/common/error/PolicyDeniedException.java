package com.example.grokbot.common.error;

/** A tool call or action was denied by the policy engine / Auto Review. */
public class PolicyDeniedException extends PlatformException {

    public PolicyDeniedException(String message) {
        super("POLICY_DENIED", message);
    }
}
