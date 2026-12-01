package com.example.grokbot.task;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.example.grokbot.task.support.BoundedConcurrencyGate;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

/** Non blocking permit gate used to bound parallel agent runs. */
@Timeout(30)
class BoundedConcurrencyGateTest {

    @Test
    void acquireCompletesImmediatelyWhileUnderLimit() {
        BoundedConcurrencyGate gate = new BoundedConcurrencyGate(2);
        StepVerifier.create(gate.acquire()).verifyComplete();
        StepVerifier.create(gate.acquire()).verifyComplete();
        assertEquals(2, gate.activeCount());
        assertEquals(0, gate.waitingCount());
        gate.release();
        gate.release();
        assertEquals(0, gate.activeCount());
    }

    @Test
    void extraAcquirerWaitsUntilRelease() {
        BoundedConcurrencyGate gate = new BoundedConcurrencyGate(1);
        StepVerifier.create(gate.acquire()).verifyComplete();
        Mono<Void> waiting = gate.acquire().cache();

        StepVerifier.create(waiting)
                .expectSubscription()
                .expectNoEvent(Duration.ofMillis(50))
                .then(() -> {
                    assertEquals(1, gate.waitingCount());
                    gate.release();
                })
                .expectComplete()
                .verify(Duration.ofSeconds(5));
        assertEquals(1, gate.activeCount());
    }

    @Test
    void cancelledWaiterIsRemovedAndPermitIsNotLeaked() {
        BoundedConcurrencyGate gate = new BoundedConcurrencyGate(1);
        StepVerifier.create(gate.acquire()).verifyComplete();

        Disposable waiter = gate.acquire().subscribe();
        assertEquals(1, gate.waitingCount());
        waiter.dispose();
        assertEquals(0, gate.waitingCount());

        gate.release();
        assertEquals(0, gate.activeCount());
        StepVerifier.create(gate.acquire()).verifyComplete();
        gate.release();
        assertEquals(0, gate.activeCount());
    }

    @Test
    void maxConcurrentIsAtLeastOne() {
        BoundedConcurrencyGate gate = new BoundedConcurrencyGate(0);
        assertEquals(1, gate.maxConcurrent());
        StepVerifier.create(gate.acquire()).verifyComplete();
        gate.release();
        assertTrue(gate.activeCount() == 0);
    }
}
