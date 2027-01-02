package com.ticketledger.service.cinema;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import jakarta.persistence.EntityManager;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.CinemaProperties;
import com.ticketledger.domain.entity.Screen;
import com.ticketledger.domain.entity.ScreenSeat;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.enums.AdminLogAction;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.ScreenSeatRepository;
import com.ticketledger.dto.cinema.ChangeSeatPlanRequest;
import com.ticketledger.dto.cinema.ChangeSeatPlanRequest.Place;
import com.ticketledger.dto.cinema.ChangeSeatPlanRequest.Row;
import com.ticketledger.dto.cinema.SeatPlanResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.rights.AdminAuditLogService;

import lombok.RequiredArgsConstructor;

/** The plan of a screen is saved as a whole. Shows have copies, so a new plan changes none of them. */
@Service
@RequiredArgsConstructor
public class SeatPlanService {

    private final ScreenRepository screenRepository;
    private final ScreenSeatRepository seatRepository;
    private final EntityManager entityManager;
    private final CinemaLocks locks;
    private final AdminAuditLogService auditLog;
    private final CinemaProperties properties;

    /** Both queries see the same moment, so the version always belongs to the seats. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public SeatPlanResponse find(UUID screenId) {
        Screen screen = screenRepository
                .findById(screenId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.SCREEN_NOT_FOUND, Map.of("id", screenId)));
        return SeatPlanResponse.of(screen.getVersion(), seatRepository.findOfScreen(screenId));
    }

    @Transactional
    public SeatPlanResponse replace(UUID screenId, ChangeSeatPlanRequest request, UUID adminId) {
        Screen screen = locks.screen(screenId);
        screen.requireVersion(request.version());
        List<UUID> typeIds =
                request.seatTypes().stream().map(ChangeSeatPlanRequest.Type::id).toList();
        Map<UUID, SeatType> types = locks.sharedSeatTypes(screen.getTheater().getId(), typeIds);
        requireNoMistakes(request, typeIds, types.keySet());
        SeatPlanResponse before = SeatPlanResponse.of(screen.getVersion(), seatRepository.findOfScreen(screenId));

        seatRepository.deleteOfScreen(screenId);
        List<ScreenSeat> seats = new ArrayList<>();
        for (Row row : request.rows()) {
            for (Place place : row.seats()) {
                var seat = new ScreenSeat();
                seat.setScreen(screen);
                seat.setSeatType(Objects.requireNonNull(types.get(typeIds.get(place.type()))));
                seat.setSeatRow(row.name());
                seat.setSeatNumber(place.number());
                seat.setX(place.x());
                seat.setY(row.y());
                seat.setWheelchair(Boolean.TRUE.equals(place.wheelchair()));
                // Not saveAll: it would first ask for each of them whether it exists.
                entityManager.persist(seat);
                seats.add(seat);
            }
        }
        screen.raiseVersion();
        entityManager.flush();

        SeatPlanResponse after = SeatPlanResponse.of(screen.getVersion(), seats);
        auditLog.logTheaterChange(AdminLogAction.CHANGE_SEAT_PLAN, screen.getTheater(), adminId, before, after);
        return after;
    }

    /** Names all mistakes at once, by the seats that have them. */
    private void requireNoMistakes(ChangeSeatPlanRequest request, List<UUID> typeIds, Set<UUID> known) {
        long count =
                request.rows().stream().mapToLong(row -> row.seats().size()).sum();
        if (count > properties.maxSeatsPerScreen()) {
            throw new ApplicationException(
                    ErrorCode.INVALID_SEAT_PLAN, Map.of("seats", count, "maximum", properties.maxSeatsPerScreen()));
        }
        Set<String> rows = new HashSet<>();
        Set<String> rowTwice = new TreeSet<>();
        Set<String> names = new HashSet<>();
        Set<String> nameTwice = new TreeSet<>();
        Map<List<Integer>, String> places = new HashMap<>();
        Set<String> placeTwice = new TreeSet<>();
        Set<String> unknownType = new TreeSet<>();
        for (Row row : request.rows()) {
            if (!rows.add(row.name())) {
                rowTwice.add(row.name());
            }
            for (Place place : row.seats()) {
                String name = row.name() + place.number();
                if (!names.add(name)) {
                    nameTwice.add(name);
                }
                String other = places.putIfAbsent(List.of(place.x(), row.y()), name);
                if (other != null) {
                    placeTwice.addAll(List.of(other, name));
                }
                boolean isInList = place.type() >= 0 && place.type() < typeIds.size();
                if (!isInList || !known.contains(typeIds.get(place.type()))) {
                    unknownType.add(name);
                }
            }
        }
        Map<String, Object> mistakes = new LinkedHashMap<>();
        Map.of("rowTwice", rowTwice, "nameTwice", nameTwice, "placeTwice", placeTwice, "unknownType", unknownType)
                .forEach((mistake, found) -> {
                    if (!found.isEmpty()) {
                        mistakes.put(mistake, found);
                    }
                });
        if (!mistakes.isEmpty()) {
            throw new ApplicationException(ErrorCode.INVALID_SEAT_PLAN, mistakes);
        }
    }
}
