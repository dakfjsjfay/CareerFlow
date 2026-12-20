package com.team.resume.rpa;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.team.resume.common.BusinessException;

class RpaTaskStatusTest {

    @Test
    void mainFlowTransitionsAreAllowed() {
        assertTrue(RpaTaskStatus.PENDING.canTransitionTo(RpaTaskStatus.STARTING));
        assertTrue(RpaTaskStatus.STARTING.canTransitionTo(RpaTaskStatus.WAITING_LOGIN));
        assertTrue(RpaTaskStatus.WAITING_LOGIN.canTransitionTo(RpaTaskStatus.FILLING));
        assertTrue(RpaTaskStatus.FILLING.canTransitionTo(RpaTaskStatus.WAITING_CONFIRM));
        assertTrue(RpaTaskStatus.WAITING_CONFIRM.canTransitionTo(RpaTaskStatus.SUBMITTED));
    }

    @Test
    void pauseAndResume() {
        assertTrue(RpaTaskStatus.STARTING.canTransitionTo(RpaTaskStatus.PAUSED));
        assertTrue(RpaTaskStatus.WAITING_LOGIN.canTransitionTo(RpaTaskStatus.PAUSED));
        assertTrue(RpaTaskStatus.FILLING.canTransitionTo(RpaTaskStatus.PAUSED));
        assertFalse(RpaTaskStatus.WAITING_CONFIRM.canTransitionTo(RpaTaskStatus.PAUSED));
        assertTrue(RpaTaskStatus.PAUSED.canTransitionTo(RpaTaskStatus.WAITING_LOGIN));
        assertTrue(RpaTaskStatus.PAUSED.canTransitionTo(RpaTaskStatus.FILLING));
    }

    @Test
    void terminalStatusesRejectAllTransitions() {
        for (RpaTaskStatus terminal : new RpaTaskStatus[]{
                RpaTaskStatus.SUBMITTED, RpaTaskStatus.FAILED, RpaTaskStatus.CANCELLED}) {
            assertTrue(terminal.isTerminal());
            for (RpaTaskStatus target : RpaTaskStatus.values()) {
                assertFalse(terminal.canTransitionTo(target),
                        terminal + " 不应允许流转到 " + target);
            }
        }
    }

    @Test
    void illegalTransitionsAreRejected() {
        assertFalse(RpaTaskStatus.PENDING.canTransitionTo(RpaTaskStatus.SUBMITTED));
        assertFalse(RpaTaskStatus.PENDING.canTransitionTo(RpaTaskStatus.FILLING));
        assertFalse(RpaTaskStatus.WAITING_CONFIRM.canTransitionTo(RpaTaskStatus.FILLING));
        assertFalse(RpaTaskStatus.SUBMITTED.canTransitionTo(RpaTaskStatus.FAILED));
    }

    @Test
    void fromParsesAndRejectsInvalid() {
        assertEquals(RpaTaskStatus.WAITING_CONFIRM, RpaTaskStatus.from(" waiting_confirm "));
        assertThrows(BusinessException.class, () -> RpaTaskStatus.from("NOPE"));
        assertThrows(BusinessException.class, () -> RpaTaskStatus.from(""));
    }
}
