package com.mewcode.llm;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CancellationTokenTest {
    @Test
    void cancellingParentCancelsItsChildAndRunsListeners() {
        CancellationToken parent = new CancellationToken();
        CancellationToken child = CancellationToken.childOf(parent);
        AtomicBoolean notified = new AtomicBoolean();
        child.onCancel(() -> notified.set(true));

        parent.cancel();

        assertTrue(child.isCancelled());
        assertTrue(notified.get());
    }

    @Test
    void childCreatedFromCancelledParentIsAlreadyCancelled() {
        CancellationToken parent = new CancellationToken();
        parent.cancel();

        CancellationToken child = CancellationToken.childOf(parent);

        assertTrue(child.isCancelled());
        assertFalse(child.cancel());
    }
}
