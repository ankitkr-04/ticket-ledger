package com.ticketledger.service;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.AdminProperties;
import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.PaymentProvider;
import com.ticketledger.domain.repository.AdminAuditLogRepository;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class AdminAuditLogService {

    private final AdminAuditLogRepository adminAuditLogRepository;
    private final BookingRepository bookingRepository;
    private final UserRepository userRepository;
    private final ShowtimeRepository showtimeRepository;
    private final TheaterRepository theaterRepository;
    private final AdminProperties adminProperties;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void logAction(UUID adminId, UUID bookingId, AdminLogAction action, AdminLogStatus status, String reason) {
        UUID actorId = (adminId != null) ? adminId : adminProperties.systemUserId();
        User admin = userRepository.getReferenceById(actorId);

        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));

        AdminAuditLog logEntry = new AdminAuditLog();
        logEntry.setBooking(booking);

        // A query, because async callers have no open session to follow lazy relations with.
        UUID theaterId = bookingRepository.findTheaterIdById(bookingId).orElseThrow();
        logEntry.setTheater(theaterRepository.getReferenceById(theaterId));

        logEntry.setAdminUser(admin);
        logEntry.setAction(action);
        logEntry.setStatus(status);
        logEntry.setReason(reason);

        if (status == AdminLogStatus.COMPLETED) {
            logEntry.setCompletedAt(Instant.now());
        }

        adminAuditLogRepository.save(logEntry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AdminAuditLog createRefundLog(UUID bookingId, UUID adminId, String reason, String idempotencyKey) {
        Booking booking = bookingRepository
                .findById(bookingId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.BOOKING_NOT_FOUND, Map.of("bookingId", bookingId)));

        User admin = userRepository.getReferenceById(adminId);

        AdminAuditLog logEntry = new AdminAuditLog();
        logEntry.setBooking(booking);
        logEntry.setTheater(booking.getShowtime().getScreen().getTheater());
        logEntry.setAdminUser(admin);
        logEntry.setAction(AdminLogAction.REFUND);
        logEntry.setStatus(AdminLogStatus.INITIATED);
        logEntry.setReason(reason);
        logEntry.setIdempotencyKey(idempotencyKey);
        logEntry.setProvider(PaymentProvider.STRIPE);

        return adminAuditLogRepository.save(logEntry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeLog(UUID logId, String providerRefundId) {
        AdminAuditLog logEntry = adminAuditLogRepository.findById(logId).orElseThrow();

        logEntry.setStatus(AdminLogStatus.COMPLETED);
        logEntry.setProviderRefundId(providerRefundId);
        logEntry.setCompletedAt(Instant.now());

        adminAuditLogRepository.save(logEntry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void failLog(UUID logId, @Nullable String errorReason) {
        AdminAuditLog logEntry = adminAuditLogRepository.findById(logId).orElseThrow();

        logEntry.setStatus(AdminLogStatus.FAILED);
        logEntry.setReason(logEntry.getReason() + " | ERROR: " + errorReason);

        adminAuditLogRepository.save(logEntry);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AdminAuditLog createShowtimeLog(
            UUID showtimeId, UUID adminId, AdminLogAction action, String reason, String idempotencyKey) {
        Showtime showtime = showtimeRepository
                .findById(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        User admin = userRepository.getReferenceById(adminId);

        AdminAuditLog logEntry = new AdminAuditLog();
        logEntry.setShowtime(showtime);
        logEntry.setTheater(showtime.getScreen().getTheater());
        logEntry.setAdminUser(admin);
        logEntry.setAction(action);
        logEntry.setStatus(AdminLogStatus.COMPLETED);
        logEntry.setCompletedAt(Instant.now());
        logEntry.setReason(reason);
        logEntry.setIdempotencyKey(idempotencyKey);

        return adminAuditLogRepository.save(logEntry);
    }

    public void logSystemAction(UUID bookingId, AdminLogAction action, AdminLogStatus status, String reason) {
        logAction(adminProperties.systemUserId(), bookingId, action, status, reason);
    }
}
