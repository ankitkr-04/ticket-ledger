package com.ticketledger.service.cinema;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.RefundRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.dto.cinema.ChangeTheaterRequest;
import com.ticketledger.dto.cinema.ChangeTheaterRulesRequest;
import com.ticketledger.dto.cinema.CreateTheaterRequest;
import com.ticketledger.dto.cinema.TheaterResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Constraints;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class TheaterService {

    private static final String UNIQUE_NAME = "idx_theaters_name_city_active";

    private final TheaterRepository theaterRepository;
    private final ShowtimeRepository showtimeRepository;
    private final RefundRepository refundRepository;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;
    private final CinemaProperties properties;

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<TheaterResponse> listAll(@Nullable UUID cursor) {
        return Pages.answer(
                theaterRepository.findPage(Pages.before(cursor), Pages.LIMIT), Theater::getId, this::answer);
    }

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<TheaterResponse> listOf(UUID adminId, @Nullable UUID cursor) {
        return Pages.answer(
                theaterRepository.findPageOf(adminId, Pages.before(cursor), Pages.LIMIT), Theater::getId, this::answer);
    }

    @Transactional(readOnly = true)
    public TheaterResponse find(UUID theaterId) {
        return theaterRepository
                .findVisible(theaterId)
                .map(this::answer)
                .orElseThrow(() -> new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("id", theaterId)));
    }

    /** Gives nobody a right there, not even the owner. */
    @Transactional
    public TheaterResponse create(CreateTheaterRequest request, UUID ownerId) {
        var theater = new Theater();
        theater.setName(request.name());
        theater.setCity(request.city());
        theater.setAddress(request.address());
        theater.setTimeZone(ZoneId.of(request.timeZone()));
        return save(theater, AdminLogAction.CREATE_THEATER, ownerId, null);
    }

    @Transactional
    public TheaterResponse change(UUID theaterId, ChangeTheaterRequest request, UUID ownerId) {
        Theater theater = locks.theater(theaterId);
        theater.requireVersion(request.version());
        TheaterResponse before = answer(theater);
        if (request.name() != null) {
            theater.setName(request.name());
        }
        if (request.city() != null) {
            theater.setCity(request.city());
        }
        if (request.address() != null) {
            theater.setAddress(request.address().orElse(null));
        }
        if (request.timeZone() != null) {
            theater.setTimeZone(ZoneId.of(request.timeZone()));
        }
        return save(theater, AdminLogAction.CHANGE_THEATER, ownerId, before);
    }

    @Transactional
    public TheaterResponse changeRules(UUID theaterId, ChangeTheaterRulesRequest request, UUID adminId) {
        Theater theater = locks.theater(theaterId);
        theater.requireVersion(request.version());
        TheaterResponse before = answer(theater);
        if (request.breakMinutes() != null) {
            theater.setBreakMinutes(request.breakMinutes().orElse(null));
        }
        if (request.maxSeatsPerCustomer() != null) {
            theater.setMaxSeatsPerCustomer(request.maxSeatsPerCustomer().orElse(null));
        }
        if (request.cancelBefore() != null) {
            theater.setCancelBefore(
                    request.cancelBefore().map(Duration::ofSeconds).orElse(null));
        }
        return save(theater, AdminLogAction.CHANGE_THEATER, adminId, before);
    }

    /** The rights stay, so that its admins can still pay money back for old bookings. */
    @Transactional
    public void hide(UUID theaterId, UUID ownerId) {
        Theater theater = locks.theater(theaterId);
        Instant now = Instant.now();
        if (showtimeRepository.existsComingInTheater(theaterId, now)) {
            throw new ApplicationException(ErrorCode.HAS_COMING_SHOWS);
        }
        if (refundRepository.existsUnfinishedInTheater(theaterId)) {
            throw new ApplicationException(ErrorCode.HAS_OPEN_REFUNDS);
        }
        auditLog.logTheaterChange(AdminLogAction.DELETE_THEATER, theater, ownerId, answer(theater), null);
        theater.hide();
        showtimeRepository.hideDraftsOfTheater(theaterId, now);
    }

    private TheaterResponse save(
            Theater theater, AdminLogAction action, UUID actorId, @Nullable TheaterResponse before) {
        Theater saved = Constraints.saveUnique(theaterRepository, theater, UNIQUE_NAME);
        TheaterResponse after = answer(saved);
        auditLog.logTheaterChange(action, saved, actorId, before, after);
        return after;
    }

    private TheaterResponse answer(Theater theater) {
        return TheaterResponse.fromEntity(theater, properties);
    }
}
