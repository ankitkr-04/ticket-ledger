package com.ticketledger.service.report;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.base.BaseEntity;
import com.ticketledger.domain.entity.AdminAuditLog;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.AdminAuditLogRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.AuditLogEntry;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/** What admins, and the system in their place, have done. Newest first. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
public class AuditLogReports {

    private final AdminAuditLogRepository auditLogRepository;
    private final UserRepository userRepository;

    /** @param action null for all */
    public ListResponse<AuditLogEntry> ofTheater(
            UUID theaterId, @Nullable AdminLogAction action, @Nullable UUID cursor) {
        return answer(
                auditLogRepository.findPageOfTheater(theaterId, action, Pages.before(cursor), Pages.LIMIT), false);
    }

    /** @param action null for all */
    public ListResponse<AuditLogEntry> ofPlatform(@Nullable AdminLogAction action, @Nullable UUID cursor) {
        return answer(auditLogRepository.findPage(action, Pages.before(cursor), Pages.LIMIT), true);
    }

    private ListResponse<AuditLogEntry> answer(List<AdminAuditLog> found, boolean forOwner) {
        People people = People.find(
                userRepository,
                found.stream().map(entry -> entry.getAdminUser().getId()).toList());
        return Pages.answer(
                found,
                AdminAuditLog::getId,
                entry -> new AuditLogEntry(
                        entry.getId(),
                        entry.getCreatedAt(),
                        entry.getAction(),
                        entry.getStatus(),
                        people.actor(entry.getAdminUser().getId()),
                        idOf(entry.getTheater()),
                        idOf(entry.getShowtime()),
                        idOf(entry.getBooking()),
                        idOf(entry.getMovie()),
                        readable(entry.getReason(), forOwner),
                        entry.getDetails(),
                        forOwner ? entry.getProviderRefundId() : null));
    }

    /** Failed refunds append their last error to the reason. What a person wrote before it stays as it is. */
    private static @Nullable String readable(@Nullable String reason, boolean forOwner) {
        if (reason == null) {
            return null;
        }
        int mark = reason.indexOf(AdminAuditLogService.ERROR_MARK);
        if (mark < 0) {
            return reason;
        }
        String error = InternalTexts.withoutExceptions(reason.substring(mark));
        return reason.substring(0, mark) + (forOwner ? error : InternalTexts.withoutProviderIds(error));
    }

    /** Reads only the foreign key, so it needs no query. */
    private static @Nullable UUID idOf(@Nullable BaseEntity entity) {
        return entity == null ? null : entity.getId();
    }
}
