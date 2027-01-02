package com.ticketledger.service.rights;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.Movie;
import com.ticketledger.domain.entity.Refund;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.enums.AdminLogStatus;
import com.ticketledger.domain.enums.RefundKind;
import com.ticketledger.domain.enums.RefundStatus;
import com.ticketledger.domain.enums.SettlementMethod;
import com.ticketledger.domain.repository.AdminAuditLogRepository;
import com.ticketledger.domain.repository.UserRepository;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Joins the transaction of the change it describes, so that both are saved or neither. A transaction of its own would
 * also need a second connection while the first one is held.
 */
@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class AdminAuditLogService {

    /** Before it stands what a person or our program gave as the reason, after it what went wrong. */
    public static final String ERROR_MARK = " | ERROR: ";

    private final AdminAuditLogRepository adminAuditLogRepository;
    private final UserRepository userRepository;
    private final AdminProperties adminProperties;
    private final JsonMapper jsonMapper;

    /** For a change that customers notice, so the admin has to give a reason. */
    public void logShowtimeStopped(
            AdminLogAction action, Showtime showtime, UUID adminId, String reason, UUID idempotencyKey) {
        AdminAuditLog entry = newEntry(adminId, action, reason);
        entry.setShowtime(showtime);
        entry.setTheater(showtime.getScreen().getTheater());
        entry.setIdempotencyKey(idempotencyKey.toString());
        entry.finish(AdminLogStatus.COMPLETED);
        adminAuditLogRepository.save(entry);
    }

    /**
     * Daily work, for which nobody has to give a reason. Nothing is written if nothing has changed.
     *
     * @param before as the client sees it, or null for something new
     * @param after the same, or null for something that is hidden now
     */
    public void logTheaterChange(
            AdminLogAction action, Theater theater, UUID actorId, @Nullable Object before, @Nullable Object after) {
        AdminAuditLog entry = newEntry(actorId, action, null);
        entry.setTheater(theater);
        saveChange(entry, before, after);
    }

    /** Like {@link #logTheaterChange}. */
    public void logShowtimeChange(
            AdminLogAction action, Showtime showtime, UUID actorId, @Nullable Object before, @Nullable Object after) {
        AdminAuditLog entry = newEntry(actorId, action, null);
        entry.setShowtime(showtime);
        entry.setTheater(showtime.getScreen().getTheater());
        saveChange(entry, before, after);
    }

    /** Like {@link #logTheaterChange}. A movie belongs to no theatre. */
    public void logMovieChange(
            AdminLogAction action, Movie movie, UUID actorId, @Nullable Object before, @Nullable Object after) {
        AdminAuditLog entry = newEntry(actorId, action, null);
        entry.setMovie(movie);
        saveChange(entry, before, after);
    }

    private void saveChange(AdminAuditLog entry, @Nullable Object before, @Nullable Object after) {
        if (Objects.equals(before, after)) {
            return;
        }
        ObjectNode details = jsonMapper.createObjectNode();
        if (before != null) {
            details.set("before", jsonMapper.valueToTree(before));
        }
        if (after != null) {
            details.set("after", jsonMapper.valueToTree(after));
        }
        entry.setDetails(details);
        entry.finish(AdminLogStatus.COMPLETED);
        adminAuditLogRepository.save(entry);
    }

    public void logLatePaymentRefused(Booking booking, String reason) {
        AdminAuditLog entry = newBookingEntry(booking, null, AdminLogAction.AUTO_RECLAMATION_CONFLICT, reason);
        entry.finish(AdminLogStatus.COMPLETED);
        adminAuditLogRepository.save(entry);
    }

    public void logRefundStarted(Refund refund, UUID adminId, UUID idempotencyKey) {
        AdminAuditLog entry = newBookingEntry(refund.getBooking(), adminId, AdminLogAction.REFUND, refund.getReason());
        entry.setIdempotencyKey(idempotencyKey.toString());
        entry.setProvider(refund.getPayment().getProvider());
        entry.setStatus(AdminLogStatus.INITIATED);
        adminAuditLogRepository.save(entry);
    }

    public void logRefundCompleted(Refund refund, String providerRefundId) {
        AdminLogAction action = refund.getKind() == RefundKind.DUPLICATE_PAYMENT
                ? AdminLogAction.DUPLICATE_PAYMENT_REFUND
                : AdminLogAction.REFUND;
        AdminAuditLog entry = startedByAdminOr(refund, action);
        entry.setProviderRefundId(providerRefundId);
        entry.finish(AdminLogStatus.COMPLETED);
        adminAuditLogRepository.save(entry);
    }

    /**
     * Who has paid the customer, how, and what names that payment. Admins of the cinema read the log too, and they do
     * not see IDs of the provider, so such a reference stands only in the refund.
     */
    public void logRefundSettled(Refund refund, UUID ownerId) {
        AdminAuditLog entry =
                newBookingEntry(refund.getBooking(), ownerId, AdminLogAction.SETTLE_REFUND, refund.getReason());
        entry.setProvider(refund.getPayment().getProvider());
        ObjectNode details = jsonMapper.createObjectNode();
        details.put("refundId", refund.getId().toString());
        SettlementMethod how = refund.getSettledHow();
        details.put("how", String.valueOf(how));
        if (how != null && !how.isAtProvider() && refund.getSettledReference() != null) {
            details.put("reference", refund.getSettledReference());
        }
        entry.setDetails(details);
        entry.finish(AdminLogStatus.COMPLETED);
        adminAuditLogRepository.save(entry);
    }

    public void logRefundFailed(Refund refund, String error) {
        AdminLogAction action = switch (refund.getKind()) {
            case ADMIN, CUSTOMER, SHOW_CANCELLED -> AdminLogAction.REFUND;
            case LATE_PAYMENT -> AdminLogAction.AUTO_RECLAMATION_REFUND_FAILED;
            case DUPLICATE_PAYMENT -> AdminLogAction.DUPLICATE_PAYMENT_REFUND;
        };
        AdminAuditLog entry = startedByAdminOr(refund, action);
        entry.setReason(entry.getReason() + ERROR_MARK + error);
        entry.finish(
                refund.getStatus() == RefundStatus.NEEDS_PERSON
                        ? AdminLogStatus.PERMANENT_FAILURE
                        : AdminLogStatus.FAILED);
        adminAuditLogRepository.save(entry);
    }

    /** Only the first end of an admin's refund closes the entry of that admin. What happens later is the system's. */
    private AdminAuditLog startedByAdminOr(Refund refund, AdminLogAction action) {
        // A second charge can be paid back while an admin's refund of the same booking is still running.
        Optional<AdminAuditLog> started = refund.getKind() == RefundKind.DUPLICATE_PAYMENT
                ? Optional.empty()
                : adminAuditLogRepository.findFirstByBookingIdAndActionAndStatusOrderByCreatedAtDesc(
                        refund.getBooking().getId(), AdminLogAction.REFUND, AdminLogStatus.INITIATED);
        return started.orElseGet(() -> {
            AdminAuditLog entry = newBookingEntry(refund.getBooking(), null, action, refund.getReason());
            entry.setProvider(refund.getPayment().getProvider());
            return entry;
        });
    }

    /** @param adminId null for the system itself */
    private AdminAuditLog newBookingEntry(
            Booking booking, @Nullable UUID adminId, AdminLogAction action, String reason) {
        AdminAuditLog entry = newEntry(adminId == null ? adminProperties.systemUserId() : adminId, action, reason);
        entry.setBooking(booking);
        entry.setTheater(booking.getShowtime().getScreen().getTheater());
        return entry;
    }

    private AdminAuditLog newEntry(UUID actorId, AdminLogAction action, @Nullable String reason) {
        AdminAuditLog entry = new AdminAuditLog();
        entry.setAdminUser(userRepository.getReferenceById(actorId));
        entry.setAction(action);
        entry.setReason(reason);
        return entry;
    }
}
