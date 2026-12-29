package io.agenticbox.tools.hosted;

/**
 * Decision produced by an on-approval handler, mirroring the TypeScript
 * {@code { approve: boolean; reason?: string }} result of the shell and
 * apply-patch {@code onApproval} callbacks.
 */
public record ApprovalDecision(boolean approve, String reason) {
    public ApprovalDecision(boolean approve) {
        this(approve, null);
    }

    public static ApprovalDecision approved() {
        return new ApprovalDecision(true, null);
    }

    public static ApprovalDecision approved(String reason) {
        return new ApprovalDecision(true, reason);
    }

    public static ApprovalDecision rejected() {
        return new ApprovalDecision(false, null);
    }

    public static ApprovalDecision rejected(String reason) {
        return new ApprovalDecision(false, reason);
    }
}
