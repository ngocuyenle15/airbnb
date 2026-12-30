package com.bookingservice.repository;

import com.bookingservice.entity.Booking;
import com.bookingservice.entity.BookingStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.QueryHints;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;
import jakarta.persistence.QueryHint;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

public interface BookingRepository extends JpaRepository<Booking, UUID> {

    long countByGuestIdAndStatusAndExpiresAtAfter(UUID guestId, BookingStatus status, LocalDateTime now);

    java.util.Optional<Booking> findByGuestIdAndIdempotencyKey(UUID guestId, String idempotencyKey);

    /**
     * Tìm booking theo roomId và khoảng thời gian (để check conflict)
     */
    @Query("SELECT b FROM Booking b WHERE b.listingId = :roomId " +
            "AND b.status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CHECKED_IN', 'CHECKED_OUT') " +
            "AND (b.status <> 'PENDING_PAYMENT' OR b.expiresAt > :now) " +
            "AND NOT (b.checkOutDate <= :checkIn OR b.checkInDate >= :checkOut)")
    List<Booking> findConflictingBookings(
            @Param("roomId") UUID roomId,
            @Param("checkIn") LocalDate checkIn,
            @Param("checkOut") LocalDate checkOut,
            @Param("now") LocalDateTime now
    );

    @Query("""
            SELECT DISTINCT b.listingId
            FROM Booking b
            WHERE b.listingId IN :listingIds
            AND b.status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CHECKED_IN', 'CHECKED_OUT')
            AND (b.status <> 'PENDING_PAYMENT' OR b.expiresAt > :now)
            AND NOT (b.checkOutDate <= :checkIn OR b.checkInDate >= :checkOut)
            """)
    List<UUID> findUnavailableListingIds(
            @Param("listingIds") List<UUID> listingIds,
            @Param("checkIn") LocalDate checkIn,
            @Param("checkOut") LocalDate checkOut,
            @Param("now") LocalDateTime now
    );

    /*
    lock theo transaction hiện tại
    auto release khi transaction commit/rollback
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(hashtext(:listingId))", nativeQuery = true)
    Boolean tryAcquireListingBookingLock(@Param("listingId") String listingId);

    /** Blocking transaction-scoped advisory lock (used on payment confirmation & host penalty counters). */
    @Query(value = "SELECT pg_advisory_xact_lock(hashtext(:lockKey))", nativeQuery = true)
    void acquireAdvisoryTransactionLock(@Param("lockKey") String lockKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM Booking b WHERE b.bookingId = :bookingId")
    java.util.Optional<Booking> findByIdForUpdate(@Param("bookingId") UUID bookingId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            SELECT b FROM Booking b
            WHERE b.status = com.bookingservice.entity.BookingStatus.PENDING_PAYMENT
            AND b.expiresAt <= :now
            """)
    List<Booking> findExpiredPendingForUpdate(
            @Param("now") LocalDateTime now,
            Pageable pageable
    );

    /** B8: CONFIRMED stays whose check-in time has passed (fallback: check-in DATE before today). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            SELECT b FROM Booking b
            WHERE b.status = com.bookingservice.entity.BookingStatus.CONFIRMED
            AND ((b.scheduledCheckInAt IS NOT NULL AND b.scheduledCheckInAt <= :now)
                 OR (b.scheduledCheckInAt IS NULL AND b.checkInDate < :today))
            """)
    List<Booking> findDueForCheckInForUpdate(@Param("now") LocalDateTime now, @Param("today") LocalDate today, Pageable pageable);

    /** B8: CHECKED_IN stays whose check-out time has passed. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            SELECT b FROM Booking b
            WHERE b.status = com.bookingservice.entity.BookingStatus.CHECKED_IN
            AND ((b.scheduledCheckOutAt IS NOT NULL AND b.scheduledCheckOutAt <= :now)
                 OR (b.scheduledCheckOutAt IS NULL AND b.checkOutDate < :today))
            """)
    List<Booking> findDueForCheckOutForUpdate(@Param("now") LocalDateTime now, @Param("today") LocalDate today, Pageable pageable);

    /** B8: CHECKED_OUT stays past the complaint window. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @QueryHints(@QueryHint(name = "jakarta.persistence.lock.timeout", value = "-2"))
    @Query("""
            SELECT b FROM Booking b
            WHERE b.status = com.bookingservice.entity.BookingStatus.CHECKED_OUT
            AND b.checkedOutAt <= :cutoff
            """)
    List<Booking> findDueForCompletionForUpdate(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);

    List<Booking> findByGuestIdAndStatusIn(UUID guestId, List<BookingStatus> statuses);

    List<Booking> findByGuestId(UUID guestId);

    @Query("""
            SELECT CASE WHEN COUNT(b) > 0 THEN true ELSE false END
            FROM Booking b
            WHERE b.listingId = :listingId
            AND b.status IN ('PENDING_PAYMENT', 'CONFIRMED', 'CHECKED_IN', 'CHECKED_OUT')
            AND (b.status <> 'PENDING_PAYMENT' OR b.expiresAt > :now)
            """)
    boolean existsActiveBlockingBooking(@Param("listingId") UUID listingId, @Param("now") LocalDateTime now);

    /**
     * Query list reservation theo một listing cho admin scope.
     * Sắp xếp check-in mới nhất trước, sau đó createdAt để host/admin dễ đọc lịch sử đặt phòng.
     */
    List<Booking> findByListingIdOrderByCheckInDateDescCreatedAtDesc(UUID listingId);

    /**
     * Query list reservation theo listing + status filter cho dashboard tab/filter.
     */
    List<Booking> findByListingIdAndStatusInOrderByCheckInDateDescCreatedAtDesc(
            UUID listingId,
            List<BookingStatus> statuses
    );

    /**
     * Query list reservation theo listing + hostId cho host scope.
     * Điều kiện hostId là lớp bảo vệ bổ sung bên cạnh phần kiểm quyền trong service.
     */
    List<Booking> findByListingIdAndHostIdOrderByCheckInDateDescCreatedAtDesc(UUID listingId, UUID hostId);

    /**
     * Query list reservation theo listing + hostId + status filter cho host dashboard.
     */
    List<Booking> findByListingIdAndHostIdAndStatusInOrderByCheckInDateDescCreatedAtDesc(
            UUID listingId,
            UUID hostId,
            List<BookingStatus> statuses
    );

    /**
     * Query reservation theo host cho scope "All listings".
     *
     * Đây là phần thay thế cho Promise.all ở frontend. Thay vì client gọi từng listing rồi tự
     * ghép kết quả, backend dùng hostId đã được xác thực để lấy đúng một tập reservation nhất quán.
     * Nếu bỏ query theo host và quay lại aggregate phía client, pagination/search sẽ chỉ đúng trong
     * từng listing riêng lẻ chứ không đúng trên toàn portfolio của host.
     */
    List<Booking> findByHostIdOrderByCheckInDateDescCreatedAtDesc(UUID hostId);

    @Query("""
    SELECT b FROM Booking b
    WHERE b.guestId = :guestId
    AND (
        :type = 'ALL'

        OR (
            :type = 'CANCELLED'
            AND (
                b.status IN (
                    com.bookingservice.entity.BookingStatus.CANCELLED_BY_GUEST,
                    com.bookingservice.entity.BookingStatus.CANCELLED_BY_HOST,
                    com.bookingservice.entity.BookingStatus.CANCELLED_BY_ADMIN
                )

                OR (
                    b.status = com.bookingservice.entity.BookingStatus.PENDING_PAYMENT
                    AND b.expiresAt < :now
                )

                OR (
                    b.status = com.bookingservice.entity.BookingStatus.EXPIRED
                )
            )
        )

        OR (
            :type = 'UPCOMING'
            AND (
                (
                    b.status IN (
                        com.bookingservice.entity.BookingStatus.CONFIRMED,
                        com.bookingservice.entity.BookingStatus.CHECKED_IN,
                        com.bookingservice.entity.BookingStatus.CHECKED_OUT
                    )
                    AND (
                        (b.scheduledCheckOutAt IS NOT NULL AND b.scheduledCheckOutAt > :now)
                        OR (b.scheduledCheckOutAt IS NULL AND b.checkOutDate >= :today)
                    )
                )

                OR (
                    b.status = com.bookingservice.entity.BookingStatus.PENDING_PAYMENT
                    AND b.expiresAt > :now
                )
            )
        )

        OR (
            :type = 'COMPLETED'
            AND b.status IN (
                com.bookingservice.entity.BookingStatus.CONFIRMED,
                com.bookingservice.entity.BookingStatus.CHECKED_IN,
                com.bookingservice.entity.BookingStatus.CHECKED_OUT,
                com.bookingservice.entity.BookingStatus.COMPLETED
            )
            AND (
                (b.scheduledCheckOutAt IS NOT NULL AND b.scheduledCheckOutAt <= :now)
                OR (b.scheduledCheckOutAt IS NULL AND b.checkOutDate < :today)
            )
        )
    )
    ORDER BY b.createdAt DESC
""")
    List<Booking> findBookingsByType(
            @Param("guestId") UUID guestId,
            @Param("type") String type,
            @Param("now") LocalDateTime now,
            @Param("today") LocalDate today
    );

    @Query("""
            SELECT b FROM Booking b
            WHERE (:hasHostId = false OR b.hostId = :hostId)
            AND (:hasListingId = false OR b.listingId = :listingId)
            AND (:hasStatuses = false OR b.status IN :statuses)
            AND (:hasDateFrom = false OR b.checkOutDate >= :dateFrom)
            AND (:hasDateTo = false OR b.checkInDate <= :dateTo)
            ORDER BY b.checkInDate DESC, b.createdAt DESC
            """)
    List<Booking> findReservationsForDashboard(
            @Param("hostId") UUID hostId,
            @Param("hasHostId") boolean hasHostId,
            @Param("listingId") UUID listingId,
            @Param("hasListingId") boolean hasListingId,
            @Param("statuses") List<BookingStatus> statuses,
            @Param("hasStatuses") boolean hasStatuses,
            @Param("dateFrom") LocalDate dateFrom,
            @Param("hasDateFrom") boolean hasDateFrom,
            @Param("dateTo") LocalDate dateTo,
            @Param("hasDateTo") boolean hasDateTo
    );

    /** Bounded variant for admin text search (K3): never load the whole bookings table. */
    @Query("""
            SELECT b FROM Booking b
            WHERE (:hasHostId = false OR b.hostId = :hostId)
            AND (:hasListingId = false OR b.listingId = :listingId)
            AND (:hasStatuses = false OR b.status IN :statuses)
            AND (:hasDateFrom = false OR b.checkOutDate >= :dateFrom)
            AND (:hasDateTo = false OR b.checkInDate <= :dateTo)
            ORDER BY b.checkInDate DESC, b.createdAt DESC
            """)
    List<Booking> findReservationsForDashboardBounded(
            @Param("hostId") UUID hostId,
            @Param("hasHostId") boolean hasHostId,
            @Param("listingId") UUID listingId,
            @Param("hasListingId") boolean hasListingId,
            @Param("statuses") List<BookingStatus> statuses,
            @Param("hasStatuses") boolean hasStatuses,
            @Param("dateFrom") LocalDate dateFrom,
            @Param("hasDateFrom") boolean hasDateFrom,
            @Param("dateTo") LocalDate dateTo,
            @Param("hasDateTo") boolean hasDateTo,
            Pageable pageable
    );

    @Query("""
            SELECT b FROM Booking b
            WHERE (:hasStatuses = false OR b.status IN :statuses)
            AND (:hasDateFrom = false OR b.checkOutDate >= :dateFrom)
            AND (:hasDateTo = false OR b.checkInDate <= :dateTo)
            ORDER BY b.checkInDate DESC, b.createdAt DESC
            """)
    Page<Booking> findAdminReservationsPage(
            @Param("statuses") List<BookingStatus> statuses,
            @Param("hasStatuses") boolean hasStatuses,
            @Param("dateFrom") LocalDate dateFrom,
            @Param("hasDateFrom") boolean hasDateFrom,
            @Param("dateTo") LocalDate dateTo,
            @Param("hasDateTo") boolean hasDateTo,
            Pageable pageable
    );
}
