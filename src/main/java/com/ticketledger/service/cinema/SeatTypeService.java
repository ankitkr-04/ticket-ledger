package com.ticketledger.service.cinema;

import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.SeatTypeRepository;
import com.ticketledger.dto.cinema.ChangeSeatTypeRequest;
import com.ticketledger.dto.cinema.CreateSeatTypeRequest;
import com.ticketledger.dto.cinema.SeatTypeResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Constraints;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class SeatTypeService {

    private static final String UNIQUE_NAME = "uq_seat_types_name";

    private final SeatTypeRepository seatTypeRepository;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<SeatTypeResponse> list(UUID theaterId, @Nullable UUID cursor) {
        return Pages.answer(
                seatTypeRepository.findPage(theaterId, Pages.before(cursor), Pages.LIMIT),
                SeatType::getId,
                SeatTypeResponse::fromEntity);
    }

    @Transactional
    public SeatTypeResponse create(UUID theaterId, CreateSeatTypeRequest request, UUID adminId) {
        var seatType = new SeatType();
        seatType.setTheater(locks.sharedTheater(theaterId));
        seatType.setName(request.name());
        return save(seatType, AdminLogAction.CREATE_SEAT_TYPE, adminId, null);
    }

    /** Shows and bookings point to the type, so they have the new name at once. */
    @Transactional
    public SeatTypeResponse change(UUID theaterId, UUID seatTypeId, ChangeSeatTypeRequest request, UUID adminId) {
        SeatType seatType = locks.seatType(theaterId, seatTypeId);
        seatType.requireVersion(request.version());
        SeatTypeResponse before = SeatTypeResponse.fromEntity(seatType);
        if (request.name() != null) {
            seatType.setName(request.name());
        }
        return save(seatType, AdminLogAction.CHANGE_SEAT_TYPE, adminId, before);
    }

    @Transactional
    public void hide(UUID theaterId, UUID seatTypeId, UUID adminId) {
        SeatType seatType = locks.seatType(theaterId, seatTypeId);
        if (seatTypeRepository.isInUse(seatTypeId)) {
            throw new ApplicationException(ErrorCode.SEAT_TYPE_IN_USE);
        }
        SeatTypeResponse before = SeatTypeResponse.fromEntity(seatType);
        auditLog.logTheaterChange(AdminLogAction.DELETE_SEAT_TYPE, seatType.getTheater(), adminId, before, null);
        seatType.hide();
    }

    private SeatTypeResponse save(
            SeatType seatType, AdminLogAction action, UUID adminId, @Nullable SeatTypeResponse before) {
        SeatType saved = Constraints.saveUnique(seatTypeRepository, seatType, UNIQUE_NAME);
        SeatTypeResponse after = SeatTypeResponse.fromEntity(saved);
        auditLog.logTheaterChange(action, saved.getTheater(), adminId, before, after);
        return after;
    }
}
