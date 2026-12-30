package com.ticketledger.service.cinema;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.base.SoftDeletableEntity;
import com.ticketledger.domain.entity.Screen;
import com.ticketledger.domain.entity.SeatType;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.repository.ScreenRepository;
import com.ticketledger.domain.repository.SeatTypeRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.RequiredArgsConstructor;

/**
 * Locks the rows of a cinema, always in this order: theatre, screen, seat types by ID, movie, showtime, seats by ID.
 * Whoever works below a theatre shares its lock, so that it cannot be hidden in the meantime. Bookings begin at the
 * showtime and never wait for the rows before it.
 *
 * <p>What was hidden while we waited is not found.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class CinemaLocks {

    private final TheaterRepository theaterRepository;
    private final ScreenRepository screenRepository;
    private final SeatTypeRepository seatTypeRepository;

    public Theater theater(UUID theaterId) {
        return visible(theaterRepository.findByIdWithLock(theaterId), ErrorCode.THEATER_NOT_FOUND, theaterId);
    }

    public Theater sharedTheater(UUID theaterId) {
        return visible(theaterRepository.findByIdWithSharedLock(theaterId), ErrorCode.THEATER_NOT_FOUND, theaterId);
    }

    /** Shares the lock on its theatre too. */
    public Screen screen(UUID screenId) {
        UUID theaterId = screenRepository
                .findTheaterIdOfVisible(screenId)
                .orElseThrow(() -> notFound(ErrorCode.SCREEN_NOT_FOUND, screenId));
        sharedTheater(theaterId);
        return visible(screenRepository.findByIdWithLock(screenId), ErrorCode.SCREEN_NOT_FOUND, screenId);
    }

    /** Shares the lock on its theatre too. A seat type of another theatre is not found. */
    public SeatType seatType(UUID theaterId, UUID seatTypeId) {
        sharedTheater(theaterId);
        return visible(
                seatTypeRepository
                        .findByIdWithLock(seatTypeId)
                        .filter(found -> found.getTheater().getId().equals(theaterId)),
                ErrorCode.SEAT_TYPE_NOT_FOUND,
                seatTypeId);
    }

    /** For whoever has the theatre already. Seat types that are hidden or of another theatre are missing in the answer. */
    public Map<UUID, SeatType> sharedSeatTypes(UUID theaterId, Collection<UUID> seatTypeIds) {
        return seatTypeRepository.shareVisible(theaterId, seatTypeIds).stream()
                .collect(Collectors.toMap(SeatType::getId, Function.identity()));
    }

    private static <T extends SoftDeletableEntity> T visible(Optional<T> found, ErrorCode code, UUID id) {
        return found.filter(row -> !row.isHidden()).orElseThrow(() -> notFound(code, id));
    }

    private static ApplicationException notFound(ErrorCode code, UUID id) {
        return new ApplicationException(code, Map.of("id", id));
    }
}
