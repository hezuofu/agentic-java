package io.agenticbox.approval;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports the approval-record algebra from {@code runContext.ts}. */
class ApprovalRecordTest {

    @Test
    void approvalDefaultFollowsTheReferencePrecedence() {
        assertNull(ApprovalRecord.empty().approvalDefault());
        assertEquals(Boolean.TRUE, ApprovalRecord.approveAll().approvalDefault());
        assertEquals(Boolean.FALSE, ApprovalRecord.rejectAll().approvalDefault());
        assertEquals(Boolean.FALSE,
                ApprovalRecord.builder().approved(true).defaultDecision(false).build().approvalDefault());
        assertEquals(Boolean.TRUE,
                ApprovalRecord.builder().approved(true).rejected(true).build().approvalDefault());
    }

    @Test
    void normalizationMaterialisesCallIdsAndResolvesTheDefault() {
        ApprovalRecord record = ApprovalRecord.builder().approved(true)
                .addApproved("call-1").build().normalized();
        assertEquals(Boolean.TRUE, record.defaultDecision());
        assertFalse(record.approvesAll());
        assertEquals(List.of("call-1"), record.approved());
    }

    @Test
    void mergeUnionsCallIdsWithoutDuplicates() {
        ApprovalRecord current = ApprovalRecord.builder().addApproved("a").build();
        ApprovalRecord incoming = ApprovalRecord.builder().addApproved("b").addApproved("a").build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, false);
        assertEquals(List.of("a", "b"), merged.approved());
    }

    @Test
    void nonAggregateMergeKeepsTrustedCurrentDecisions() {
        ApprovalRecord current = ApprovalRecord.builder().addRejected("a").build();
        ApprovalRecord incoming = ApprovalRecord.builder().addApproved("a").build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, false);
        assertEquals(List.of(), merged.approved());
        assertEquals(List.of("a"), merged.rejected());
    }

    @Test
    void aggregateMergeKeepsBothOwners() {
        ApprovalRecord current = ApprovalRecord.builder().addRejected("a").build();
        ApprovalRecord incoming = ApprovalRecord.builder().addApproved("a").build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, true, false);
        assertEquals(List.of("a"), merged.approved());
        assertEquals(List.of("a"), merged.rejected());
    }

    @Test
    void preserveCurrentDefaultWinsAndDropsIncomingStickyMessage() {
        ApprovalRecord current = ApprovalRecord.builder().defaultDecision(true).build();
        ApprovalRecord incoming = ApprovalRecord.builder().defaultDecision(false)
                .stickyRejectMessage("nope").build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, true);
        assertEquals(Boolean.TRUE, merged.defaultDecision());
        assertNull(merged.stickyRejectMessage());
    }

    @Test
    void mergedDefaultsAreTrueWhenEitherSideIsTrue() {
        ApprovalRecord current = ApprovalRecord.builder().rejected(true).build();
        ApprovalRecord incoming = ApprovalRecord.builder().approved(true).build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, false);
        assertEquals(Boolean.TRUE, merged.defaultDecision());
    }

    @Test
    void currentMessagesWinAndDanglingMessagesAreDropped() {
        ApprovalRecord current = ApprovalRecord.builder()
                .addRejected("a").putMessage("a", "current")
                .build();
        ApprovalRecord incoming = ApprovalRecord.builder()
                .putMessage("a", "incoming").putMessage("b", "kept")
                .build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, false);
        assertEquals(Map.of("a", "current", "b", "kept"), merged.messages());
    }

    @Test
    void messagesForCurrentRejectionsWithoutOwnMessageAreRemoved() {
        ApprovalRecord current = ApprovalRecord.builder().addRejected("a").build();
        ApprovalRecord incoming = ApprovalRecord.builder().putMessage("a", "incoming").build();
        ApprovalRecord merged = ApprovalRecord.merge(current, incoming, false, false);
        // The incoming decision for "a" is dropped, so its message goes with it.
        assertNull(merged.messages());
    }

    @Test
    void stickyRejectMessagePrefersTheCurrentRecord() {
        ApprovalRecord current = ApprovalRecord.builder().stickyRejectMessage("current").build();
        ApprovalRecord incoming = ApprovalRecord.builder().stickyRejectMessage("incoming").build();
        assertEquals("current", ApprovalRecord.merge(current, incoming, false, false).stickyRejectMessage());
        assertEquals("incoming",
                ApprovalRecord.merge(ApprovalRecord.empty(), incoming, false, false).stickyRejectMessage());
    }

    @Test
    void rejectedDefaultsFreezeTheCurrentStickyMessage() {
        ApprovalRecord current = ApprovalRecord.builder().rejected(true).build();
        ApprovalRecord incoming = ApprovalRecord.builder().stickyRejectMessage("incoming").build();
        assertNull(ApprovalRecord.merge(current, incoming, false, false).stickyRejectMessage());
    }

    @Test
    void perCallHelpersRecordDecisionsAndMessages() {
        ApprovalRecord approved = ApprovalRecord.approveAll().withApproval("call-1");
        assertFalse(approved.approvesAll());
        assertTrue(approved.approves("call-1"));

        ApprovalRecord rejected = ApprovalRecord.rejectAll().withRejection("call-2", "denied");
        assertFalse(rejected.rejectsAll());
        assertTrue(rejected.rejects("call-2"));
        assertEquals(Map.of("call-2", "denied"), rejected.messages());
        assertThrows(NullPointerException.class, () -> rejected.withApproval(null));
    }

    @Test
    void equalityCoversEveryField() {
        ApprovalRecord a = ApprovalRecord.builder().addApproved("x").putMessage("x", "m").build();
        ApprovalRecord b = ApprovalRecord.builder().addApproved("x").putMessage("x", "m").build();
        assertEquals(a, b);
        assertEquals(a.hashCode(), b.hashCode());
        assertFalse(a.equals(ApprovalRecord.builder().addApproved("y").build()));
        assertFalse(a.isEmpty());
        assertTrue(ApprovalRecord.empty().isEmpty());
    }

    @Test
    void builderCopiesInputCollections() {
        java.util.List<String> ids = new java.util.ArrayList<>(List.of("a"));
        ApprovalRecord record = ApprovalRecord.builder().approvedIds(ids).build();
        ids.add("b");
        assertEquals(List.of("a"), record.approved());
        assertThrows(UnsupportedOperationException.class, () -> record.approved().add("c"));
    }
}
