package com.paymentservice.service;

import com.paymentservice.event.RefundQueuedEvent;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Sends automatic refunds to VNPAY once the transaction that queued them has committed. Runs on its
 * own thread: during afterCommit the caller's connection is still bound, and the IPN must not wait
 * for VNPAY. A refund lost here (crash, full queue) is still PENDING in the database and is picked
 * up by {@link PaymentReconciliationService#dispatchQueuedRefunds()}.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class QueuedRefundDispatcher {
    private final RefundService refundService;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
            2, 2, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(200),
            runnable -> new Thread(runnable, "refund-dispatch"));
    private volatile boolean stopping;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onRefundQueued(RefundQueuedEvent event) {
        try {
            executor.execute(() -> {
                if (stopping) {
                    return;
                }
                try {
                    refundService.dispatchQueuedRefund(event.refundId());
                } catch (RuntimeException exception) {
                    log.error("Dispatch of queued refund {} failed; reconciliation will follow up",
                            event.refundId(), exception);
                }
            });
        } catch (RejectedExecutionException exception) {
            log.warn("Refund dispatch queue is full; refund {} is left to reconciliation", event.refundId());
        }
    }

    @PreDestroy
    void shutdown() throws InterruptedException {
        stopping = true;
        executor.shutdown();
        // An in-flight VNPAY call takes at most connect + read timeout; let its result be stored.
        executor.awaitTermination(25, TimeUnit.SECONDS);
    }
}
