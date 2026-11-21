package com.bookingservice.service;

import com.bookingservice.entity.ComplaintStatus;
import com.bookingservice.repository.BookingComplaintRepository;
import com.bookingservice.repository.BookingRepository;
import com.bookingservice.repository.client.ListingClient;
import com.bookingservice.repository.client.PaymentClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ComplaintSchedulerBatchingTest {

    @Test
    void limitsAutomaticEscalationToOneBoundedBatch() {
        BookingComplaintRepository repository = mock(BookingComplaintRepository.class);
        ComplaintService service = serviceWith(repository);
        when(repository.findByStatusAndHostResponseDeadlineBeforeOrderByHostResponseDeadlineAsc(
                eq(ComplaintStatus.WAITING_HOST_RESPONSE), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of());

        service.autoEscalateOverdueComplaints();

        var pageableCaptor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByStatusAndHostResponseDeadlineBeforeOrderByHostResponseDeadlineAsc(
                eq(ComplaintStatus.WAITING_HOST_RESPONSE), any(LocalDateTime.class), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(100);
    }

    @Test
    void limitsAutomaticClosureToOneBoundedBatch() {
        BookingComplaintRepository repository = mock(BookingComplaintRepository.class);
        ComplaintService service = serviceWith(repository);
        when(repository.findByStatusInAndResolvedAtBeforeOrderByResolvedAtAsc(
                any(), any(LocalDateTime.class), any(Pageable.class)))
                .thenReturn(List.of());

        service.autoCloseFinalizedComplaints();

        var pageableCaptor = org.mockito.ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findByStatusInAndResolvedAtBeforeOrderByResolvedAtAsc(
                eq(List.of(ComplaintStatus.RESOLVED, ComplaintStatus.REJECTED)),
                any(LocalDateTime.class), pageableCaptor.capture());
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(100);
    }

    private ComplaintService serviceWith(BookingComplaintRepository repository) {
        return new ComplaintService(
                repository,
                mock(BookingRepository.class),
                mock(ListingClient.class),
                mock(NotificationEventPublisher.class),
                mock(RefundOutboxService.class)
        );
    }
}
