package io.agenticbox.approval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Approval bookkeeping for one tool name. Mirrors the {@code ApprovalRecord} shape and the record
 * algebra in {@code runContext.ts} ({@code cloneApprovalRecord}, {@code normalizeApprovalRecord},
 * {@code mergeApprovalRecords}, {@code mergeApprovalMessages}, {@code mergeStickyRejectMessage},
 * {@code omitCallDecisions}).
 *
 * <p>TypeScript stores {@code approved: boolean | string[]}; the JVM port keeps the two forms apart:
 * {@link #approvesAll()} is the {@code approved === true} flag and {@link #approved()} holds the
 * per-call IDs. The same split applies to {@code rejected}.</p>
 */
public final class ApprovalRecord {

    private final Boolean defaultDecision;
    private final boolean approvesAll;
    private final boolean rejectsAll;
    private final List<String> approved;
    private final List<String> rejected;
    private final Map<String, String> messages;
    private final String stickyRejectMessage;

    private ApprovalRecord(Builder builder) {
        this.defaultDecision = builder.defaultDecision;
        this.approvesAll = builder.approvesAll;
        this.rejectsAll = builder.rejectsAll;
        this.approved = List.copyOf(new ArrayList<>(new LinkedHashSet<>(builder.approvedIds)));
        this.rejected = List.copyOf(new ArrayList<>(new LinkedHashSet<>(builder.rejectedIds)));
        this.messages = builder.messages == null || builder.messages.isEmpty()
                ? null
                : Map.copyOf(new LinkedHashMap<>(builder.messages));
        this.stickyRejectMessage = builder.stickyRejectMessage;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** An empty record: no decisions at all. */
    public static ApprovalRecord empty() {
        return builder().build();
    }

    /** A record that approves every call of the tool. */
    public static ApprovalRecord approveAll() {
        return builder().approved(true).build();
    }

    /** A record that rejects every call of the tool. */
    public static ApprovalRecord rejectAll() {
        return builder().rejected(true).build();
    }

    /** An explicit default decision, or null when none was set. */
    public Boolean defaultDecision() {
        return defaultDecision;
    }

    /** True for the TypeScript {@code approved === true} form. */
    public boolean approvesAll() {
        return approvesAll;
    }

    /** True for the TypeScript {@code rejected === true} form. */
    public boolean rejectsAll() {
        return rejectsAll;
    }

    /** Per-call approvals. */
    public List<String> approved() {
        return approved;
    }

    /** Per-call rejections. */
    public List<String> rejected() {
        return rejected;
    }

    /** Per-call rejection messages, or null when none were recorded. */
    public Map<String, String> messages() {
        return messages;
    }

    /** The message reported for every rejected call of this tool. */
    public String stickyRejectMessage() {
        return stickyRejectMessage;
    }

    /**
     * The effective default. Mirrors {@code getApprovalDefault}: an explicit default wins, then
     * {@code approved === true}, then {@code rejected === true}, otherwise null (no default).
     */
    public Boolean approvalDefault() {
        if (defaultDecision != null) {
            return defaultDecision;
        }
        if (approvesAll) {
            return true;
        }
        if (rejectsAll) {
            return false;
        }
        return null;
    }

    /**
     * Returns the normalised form: the default is resolved into {@link #defaultDecision()} and both
     * call-ID lists are materialised. Mirrors {@code normalizeApprovalRecord}.
     */
    public ApprovalRecord normalized() {
        Boolean resolved = approvalDefault();
        return builder()
                .defaultDecision(resolved)
                .approved(false)
                .rejected(false)
                .approvedIds(approved)
                .rejectedIds(rejected)
                .messages(messages)
                .stickyRejectMessage(stickyRejectMessage)
                .build();
    }

    /** True when this record carries no decision and no message. */
    public boolean isEmpty() {
        return defaultDecision == null && !approvesAll && !rejectsAll
                && approved.isEmpty() && rejected.isEmpty()
                && messages == null && stickyRejectMessage == null;
    }

    /** True when the specific call has an approval on record. */
    public boolean approves(String callId) {
        return approvesAll || (callId != null && approved.contains(callId));
    }

    /** True when the specific call has a rejection on record. */
    public boolean rejects(String callId) {
        return rejectsAll || (callId != null && rejected.contains(callId));
    }

    /** Returns a copy with the call approved (all-call flags are cleared). */
    public ApprovalRecord withApproval(String callId) {
        Objects.requireNonNull(callId, "callId must not be null");
        return toBuilder().approved(false).rejected(false).addApproved(callId).build();
    }

    /** Returns a copy with the call rejected and its message recorded. */
    public ApprovalRecord withRejection(String callId, String message) {
        Objects.requireNonNull(callId, "callId must not be null");
        Builder builder = toBuilder().approved(false).rejected(false).addRejected(callId);
        if (message != null) {
            builder.putMessage(callId, message);
        }
        return builder.build();
    }

    /** Returns a copy with the explicit default decision. */
    public ApprovalRecord withDefaultDecision(Boolean value) {
        return toBuilder().defaultDecision(value).build();
    }

    /**
     * Merges {@code incoming} into {@code current}. Mirrors {@code mergeApprovalRecords}.
     *
     * @param current the trusted record already held by the context
     * @param incoming the record being merged in
     * @param aggregate true for public aggregate serialization, which keeps both owners' decisions
     *     on the same call ID and does not let the current record win
     * @param preserveCurrentDefault true when the current default must survive the merge
     */
    public static ApprovalRecord merge(ApprovalRecord current, ApprovalRecord incoming,
                                       boolean aggregate, boolean preserveCurrentDefault) {
        ApprovalRecord currentRecord = current == null ? empty() : current.normalized();
        ApprovalRecord incomingRecord = incoming == null ? empty() : incoming.normalized();

        if (!aggregate) {
            Set<String> currentIds = new LinkedHashSet<>(currentRecord.approved);
            currentIds.addAll(currentRecord.rejected);
            incomingRecord = incomingRecord.omitCallDecisions(currentIds);
        }
        if (preserveCurrentDefault && currentRecord.defaultDecision != null) {
            incomingRecord = incomingRecord.toBuilder()
                    .defaultDecision(currentRecord.defaultDecision)
                    .stickyRejectMessage(null)
                    .build();
        }

        Map<String, String> mergedMessages = mergeMessages(currentRecord, incomingRecord);
        String sticky = mergeStickyRejectMessage(currentRecord, incomingRecord);

        List<String> mergedApproved = new ArrayList<>(currentRecord.approved);
        mergedApproved.addAll(incomingRecord.approved);
        List<String> mergedRejected = new ArrayList<>(currentRecord.rejected);
        mergedRejected.addAll(incomingRecord.rejected);

        boolean hasDefault = currentRecord.defaultDecision != null
                || incomingRecord.defaultDecision != null;
        Builder builder = builder()
                .approved(false)
                .rejected(false)
                .approvedIds(mergedApproved)
                .rejectedIds(mergedRejected)
                .messages(mergedMessages)
                .stickyRejectMessage(sticky);
        if (hasDefault) {
            builder.defaultDecision(Boolean.TRUE.equals(currentRecord.defaultDecision)
                    || Boolean.TRUE.equals(incomingRecord.defaultDecision));
        }
        return builder.build();
    }

    /** Mirrors {@code mergeApprovalMessages}: the current record's messages win. */
    private static Map<String, String> mergeMessages(ApprovalRecord current, ApprovalRecord incoming) {
        Map<String, String> merged = new LinkedHashMap<>();
        if (incoming.messages != null) {
            merged.putAll(incoming.messages);
        }
        if (current.messages != null) {
            merged.putAll(current.messages);
        }
        if (merged.isEmpty()) {
            return null;
        }
        for (String callId : current.rejected) {
            boolean ownedByCurrent = current.messages != null && current.messages.containsKey(callId);
            if (!ownedByCurrent) {
                merged.remove(callId);
            }
        }
        return merged.isEmpty() ? null : merged;
    }

    /** Mirrors {@code mergeStickyRejectMessage}. */
    private static String mergeStickyRejectMessage(ApprovalRecord current, ApprovalRecord incoming) {
        if (Boolean.FALSE.equals(current.approvalDefault())) {
            return current.stickyRejectMessage;
        }
        return current.stickyRejectMessage != null
                ? current.stickyRejectMessage
                : incoming.stickyRejectMessage;
    }

    /** Mirrors {@code omitCallDecisions}: drops the decisions and messages for {@code ids}. */
    private ApprovalRecord omitCallDecisions(Set<String> ids) {
        if (ids.isEmpty()) {
            return this;
        }
        Builder builder = toBuilder();
        builder.approvedIds = new ArrayList<>(approved);
        builder.approvedIds.removeIf(ids::contains);
        builder.rejectedIds = new ArrayList<>(rejected);
        builder.rejectedIds.removeIf(ids::contains);
        if (messages != null) {
            Map<String, String> remaining = new LinkedHashMap<>(messages);
            for (String id : ids) {
                remaining.remove(id);
            }
            builder.messages = remaining.isEmpty() ? null : remaining;
        }
        return builder.build();
    }

    public Builder toBuilder() {
        return builder()
                .defaultDecision(defaultDecision)
                .approved(approvesAll)
                .rejected(rejectsAll)
                .approvedIds(approved)
                .rejectedIds(rejected)
                .messages(messages)
                .stickyRejectMessage(stickyRejectMessage);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof ApprovalRecord that
                && Objects.equals(defaultDecision, that.defaultDecision)
                && approvesAll == that.approvesAll
                && rejectsAll == that.rejectsAll
                && approved.equals(that.approved)
                && rejected.equals(that.rejected)
                && Objects.equals(messages, that.messages)
                && Objects.equals(stickyRejectMessage, that.stickyRejectMessage);
    }

    @Override
    public int hashCode() {
        return Objects.hash(defaultDecision, approvesAll, rejectsAll, approved, rejected,
                messages, stickyRejectMessage);
    }

    @Override
    public String toString() {
        return "ApprovalRecord[default=" + defaultDecision
                + ", approvedAll=" + approvesAll + ", rejectedAll=" + rejectsAll
                + ", approved=" + approved + ", rejected=" + rejected
                + (messages == null ? "" : ", messages=" + messages)
                + (stickyRejectMessage == null ? "" : ", stickyRejectMessage=" + stickyRejectMessage)
                + "]";
    }

    public static final class Builder {
        private Boolean defaultDecision;
        private boolean approvesAll;
        private boolean rejectsAll;
        private List<String> approvedIds = new ArrayList<>();
        private List<String> rejectedIds = new ArrayList<>();
        private Map<String, String> messages;
        private String stickyRejectMessage;

        public Builder defaultDecision(Boolean value) {
            this.defaultDecision = value;
            return this;
        }

        /** Sets the TypeScript {@code approved === true} flag. */
        public Builder approved(boolean value) {
            this.approvesAll = value;
            return this;
        }

        /** Sets the TypeScript {@code rejected === true} flag. */
        public Builder rejected(boolean value) {
            this.rejectsAll = value;
            return this;
        }

        public Builder approvedIds(List<String> ids) {
            if (ids != null) {
                this.approvedIds = new ArrayList<>(ids);
            }
            return this;
        }

        public Builder rejectedIds(List<String> ids) {
            if (ids != null) {
                this.rejectedIds = new ArrayList<>(ids);
            }
            return this;
        }

        public Builder addApproved(String callId) {
            this.approvedIds.add(callId);
            return this;
        }

        public Builder addRejected(String callId) {
            this.rejectedIds.add(callId);
            return this;
        }

        public Builder messages(Map<String, String> value) {
            this.messages = value == null ? null : new LinkedHashMap<>(value);
            return this;
        }

        public Builder putMessage(String callId, String message) {
            if (this.messages == null) {
                this.messages = new LinkedHashMap<>();
            }
            this.messages.put(callId, message);
            return this;
        }

        public Builder stickyRejectMessage(String value) {
            this.stickyRejectMessage = value;
            return this;
        }

        public ApprovalRecord build() {
            return new ApprovalRecord(this);
        }
    }
}
