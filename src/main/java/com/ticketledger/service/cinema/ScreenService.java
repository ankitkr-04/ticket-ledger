package com.ticketledger.service.cinema;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.Screen;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.ScreenSeatRepository;
import com.ticketledger.domain.repository.ScreenSeatRepository.SeatCount;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.dto.cinema.ChangeScreenRequest;
import com.ticketledger.dto.cinema.CreateScreenRequest;
import com.ticketledger.dto.cinema.ScreenResponse;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;
import com.ticketledger.util.Constraints;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class ScreenService {

    private static final String UNIQUE_NAME = "idx_screens_name_theater_active";

    private final ScreenRepository screenRepository;
    private final ScreenSeatRepository screenSeatRepository;
    private final ShowtimeRepository showtimeRepository;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<ScreenResponse> list(UUID theaterId, @Nullable UUID cursor) {
        List<Screen> screens = screenRepository.findPage(theaterId, Pages.before(cursor), Pages.LIMIT);
        Map<UUID, Long> seats =
                screenSeatRepository
                        .countByScreen(screens.stream().map(Screen::getId).toList())
                        .stream()
                        .collect(Collectors.toMap(SeatCount::screenId, SeatCount::seats));
        return Pages.answer(screens, Screen::getId, screen -> answer(screen, seats.getOrDefault(screen.getId(), 0L)));
    }

    @Transactional
    public ScreenResponse create(UUID theaterId, CreateScreenRequest request, UUID adminId) {
        var screen = new Screen();
        screen.setTheater(locks.sharedTheater(theaterId));
        screen.setName(request.name());
        return save(screen, 0, AdminLogAction.CREATE_SCREEN, adminId, null);
    }

    @Transactional
    public ScreenResponse change(UUID screenId, ChangeScreenRequest request, UUID adminId) {
        Screen screen = locks.screen(screenId);
        screen.requireVersion(request.version());
        long seats = screenSeatRepository.countByScreenId(screenId);
        ScreenResponse before = answer(screen, seats);
        if (request.name() != null) {
            screen.setName(request.name());
        }
        return save(screen, seats, AdminLogAction.CHANGE_SCREEN, adminId, before);
    }

    @Transactional
    public void hide(UUID screenId, UUID adminId) {
        Screen screen = locks.screen(screenId);
        if (showtimeRepository.existsComingOnScreen(screenId, Instant.now())) {
            throw new ApplicationException(ErrorCode.HAS_COMING_SHOWS);
        }
        ScreenResponse before = answer(screen, screenSeatRepository.countByScreenId(screenId));
        auditLog.logTheaterChange(AdminLogAction.DELETE_SCREEN, screen.getTheater(), adminId, before, null);
        screen.hide();
    }

    private ScreenResponse save(
            Screen screen, long seats, AdminLogAction action, UUID adminId, @Nullable ScreenResponse before) {
        Screen saved = Constraints.saveUnique(screenRepository, screen, UNIQUE_NAME);
        ScreenResponse after = answer(saved, seats);
        auditLog.logTheaterChange(action, saved.getTheater(), adminId, before, after);
        return after;
    }

    private static ScreenResponse answer(Screen screen, long seats) {
        return new ScreenResponse(screen.getId(), screen.getName(), seats, screen.getVersion());
    }
}
