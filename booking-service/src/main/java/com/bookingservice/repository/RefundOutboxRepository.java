package com.bookingservice.repository;

import com.bookingservice.entity.RefundOutbox;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface RefundOutboxRepository extends JpaRepository<RefundOutbox, UUID> {

    /** Rows are locked so two booking-service instances never send the same refund concurrently. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT r FROM RefundOutbox r
            WHERE r.status = com.bookingservice.entity.RefundOutbox.Status.PENDING
            AND r.nextAttemptAt <= :now
            ORDER BY r.nextAttemptAt
            """)
    List<RefundOutbox> findDueForUpdate(@Param("now") LocalDateTime now, Pageable pageable);

    boolean existsByBusinessCauseAndBusinessCauseId(String businessCause, UUID businessCauseId);
}
