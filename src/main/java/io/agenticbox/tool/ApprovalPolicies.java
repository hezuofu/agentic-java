package io.agenticbox.tool;

import io.agenticbox.Agent;

/**
 * Static approval policies, mirroring the {@code WeakSet} of static
 * {@code needsApproval} functions in {@code tool.ts}.
 *
 * <p>The TypeScript code decides "is this approval policy dynamic?" by identity membership in a
 * weak set of the built-in policies. On the JVM we use the two singletons below, so an application
 * supplied lambda is never mistaken for the built-in ones (identity comparison, not {@code equals}).
 */
public final class ApprovalPolicies {

    /** Always requires approval. */
    public static final Agent.ApprovalPolicy ALWAYS = (context, arguments) -> true;

    /** Never requires approval; the default. */
    public static final Agent.ApprovalPolicy NEVER = (context, arguments) -> false;

    private ApprovalPolicies() {
    }

    /** Returns the boolean shorthand used by {@code toolNeedsApproval(true|false)}. */
    public static Agent.ApprovalPolicy of(boolean required) {
        return required ? ALWAYS : NEVER;
    }

    /** True for the built-in {@link #ALWAYS} / {@link #NEVER} singletons. */
    public static boolean isStatic(Agent.ApprovalPolicy policy) {
        return policy == ALWAYS || policy == NEVER;
    }
}
