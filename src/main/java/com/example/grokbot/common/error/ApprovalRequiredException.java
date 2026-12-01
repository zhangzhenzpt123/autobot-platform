package com.example.grokbot.common.error;

/** Execution is suspended until a human (or scoped grant) approves the action. */
public class ApprovalRequiredException extends PlatformException {

    public ApprovalRequiredException(String approvalId, String reason) {
        super("APPROVAL_REQUIRED", reason, java.util.Map.of("approvalId", approvalId));
    }
}
