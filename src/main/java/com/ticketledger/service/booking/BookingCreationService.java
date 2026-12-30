package com.ticketledger.service.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.annotation.BusinessMetric;
import com.ticketledger.config.BookingProperties;
import com.ticketledger.config.PaymentProperties;
import com.ticketledger.domain.entity.Booking;
import com.ticketledger.domain.entity.BookingSeat;
import com.ticketledger.domain.entity.IdempotencyKey;
import com.ticketledger.domain.entity.Payment;
import com.ticketledger.domain.entity.Seat;
import com.ticketledger.domain.entity.Showtime;
import com.ticketledger.domain.entity.ShowtimePrice;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.BookingStatus;
import com.ticketledger.domain.enums.PaymentStatus;
import com.ticketledger.domain.enums.SeatStatus;
import com.ticketledger.domain.repository.BookingRepository;
import com.ticketledger.domain.repository.BookingSeatRepository;
import com.ticketledger.domain.repository.PaymentRepository;
import com.ticketledger.domain.repository.SeatRepository;
import com.ticketledger.domain.repository.ShowtimePriceRepository;
import com.ticketledger.domain.repository.ShowtimeRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.BookingResponse;
import com.ticketledger.dto.CreateBookingRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.IdempotencyService;
import com.ticketledger.service.context.BookingRequestContext;
import com.ticketledger.util.Constraints;
import com.ticketledger.util.CryptoUtil;

import lombok.RequiredArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class BookingCreationService {

    private static final String ONE_HOLD = "uq_bookings_one_hold";

    private final SeatRepository seatRepository;
    private final BookingRepository bookingRepository;
    private final ShowtimeRepository showtimeRepository;
    private final UserRepository userRepository;
    private final PaymentRepository paymentRepository;
    private final BookingSeatRepository bookingSeatRepository;
    private final ShowtimePriceRepository priceRepository;

    private final BookingProperties bookingProperties;
    private final PaymentProperties paymentProperties;

    private final IdempotencyService idempotencyService;
    private final JsonMapper jsonMapper;
    private final BookingRequestContext requestContext;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    @Retryable(
            includes = PessimisticLockingFailureException.class,
            maxRetries = 3,
            delay = 100,
            jitter = 50,
            multiplier = 2)
    @BusinessMetric(name = "business.booking.attempt")
    public BookingResponse createBooking(CreateBookingRequest request, UUID userId, UUID idempotencyKey) {
        setTheaterContext(request.showtimeId());

        String requestHash = requestHash(request, userId);
        if (!idempotencyService.lock(idempotencyKey, userId, requestHash)) {
            return storedResponse(idempotencyKey);
        }

        Showtime showtime = lockBookableShowtime(request.showtimeId());
        List<Seat> lockedSeats = reserveSeats(request);
        User user = verifyUser(userId);

        Booking booking = createAndSaveBooking(user, showtime);
        List<BookingSeat> bookingSeats = createAndSaveBookingSeats(booking, lockedSeats);

        BigDecimal totalAmount = calculateTotalAmount(bookingSeats);
        Payment payment = createPendingPayment(booking, totalAmount);

        BookingResponse response = BookingResponse.fromEntity(booking, bookingSeats, payment);
        saveIdempotencyResponse(idempotencyKey, response);

        return response;
    }

    private void setTheaterContext(UUID showtimeId) {
        showtimeRepository.findTheaterIdOfVisible(showtimeId).ifPresent(requestContext::setTheaterId);
    }

    private List<Seat> reserveSeats(CreateBookingRequest request) {
        List<UUID> sortedSeatIds = request.seatIds().stream().sorted().toList();
        List<Seat> lockedSeats = seatRepository.lockAllOfShowtime(sortedSeatIds, request.showtimeId());
        validateSeats(sortedSeatIds, lockedSeats, request.showtimeId());
        lockedSeats.forEach(seat -> seat.setStatus(SeatStatus.HELD));
        return seatRepository.findWithType(sortedSeatIds);
    }

    /** Locked before the seats, so that the showtime cannot be paused between this check and our commit. */
    private Showtime lockBookableShowtime(UUID showtimeId) {
        Showtime showtime = showtimeRepository
                .findByIdWithSharedLock(showtimeId)
                .orElseThrow(
                        () -> new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", showtimeId)));

        showtime.checkBookable();
        return showtime;
    }

    private User verifyUser(UUID userId) {
        return userRepository
                .findById(userId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND, Map.of("userId", userId)));
    }

    private Booking createAndSaveBooking(User user, Showtime showtime) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(bookingProperties.holdDuration());

        Booking booking = new Booking();
        booking.setUser(user);
        booking.setShowtime(showtime);
        booking.setStatus(BookingStatus.HELD);
        booking.setLockedUntil(expiresAt);
        try {
            return bookingRepository.saveAndFlush(booking);
        } catch (DataIntegrityViolationException e) {
            throw Constraints.isRefusedBy(ONE_HOLD, e) ? new ApplicationException(ErrorCode.UNPAID_BOOKING_EXISTS) : e;
        }
    }

    private List<BookingSeat> createAndSaveBookingSeats(Booking booking, List<Seat> seats) {
        // Read under the shared lock on the showtime, and whoever changes a price takes the exclusive one.
        Map<UUID, BigDecimal> prices = priceRepository
                .findOfShowtime(booking.getShowtime().getId())
                .stream()
                .collect(Collectors.toMap(price -> price.getSeatType().getId(), ShowtimePrice::getAmount));
        List<BookingSeat> bookingSeats = new ArrayList<>();
        for (Seat seat : seats) {
            BigDecimal price = prices.get(seat.getSeatType().getId());
            if (price == null) {
                throw new IllegalStateException("Showtime is on sale without a price for seat " + seat.getId());
            }
            bookingSeats.add(new BookingSeat(booking, seat, price));
        }
        return bookingSeatRepository.saveAll(bookingSeats);
    }

    private BigDecimal calculateTotalAmount(List<BookingSeat> bookingSeats) {
        return bookingSeats.stream().map(BookingSeat::getPriceAtBooking).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private void saveIdempotencyResponse(UUID idempotencyKey, BookingResponse response) {
        idempotencyService.saveResponse(idempotencyKey, HttpStatus.CREATED.value(), jsonMapper.valueToTree(response));
    }

    /**
     * Tells whether two requests with the same idempotency key ask for the same thing. Built by hand, because
     * the servers must agree on it: JSON of a map has a different order in every JVM. Add new request fields here.
     */
    static String requestHash(CreateBookingRequest request, UUID userId) {
        String seatIds = request.seatIds().stream().sorted().map(UUID::toString).collect(Collectors.joining(","));
        return CryptoUtil.sha256(
                String.join("|", userId.toString(), request.showtimeId().toString(), seatIds));
    }

    private BookingResponse storedResponse(UUID idempotencyKey) {
        JsonNode body = idempotencyService
                .findKey(idempotencyKey)
                .map(IdempotencyKey::getResponseBody)
                .orElseThrow();
        return jsonMapper.treeToValue(body, BookingResponse.class);
    }

    private Payment createPendingPayment(Booking booking, BigDecimal amount) {
        Payment payment = new Payment();
        payment.setBooking(booking);
        payment.setAmount(amount);
        payment.setCurrency(bookingProperties.currency().getCurrencyCode());
        payment.setProvider(paymentProperties.provider());
        payment.setStatus(PaymentStatus.PENDING);
        return paymentRepository.save(payment);
    }

    private void validateSeats(List<UUID> requestedIds, List<Seat> lockedSeats, UUID requestShowtimeId) {
        if (lockedSeats.size() != requestedIds.size()) {
            List<UUID> foundIds = lockedSeats.stream().map(Seat::getId).toList();
            List<UUID> missing =
                    requestedIds.stream().filter(id -> !foundIds.contains(id)).toList();
            if (!seatRepository.findAllById(missing).isEmpty()) {
                throw new ApplicationException(
                        ErrorCode.INVALID_SHOWTIME_SEATS, Map.of("requestShowtimeId", requestShowtimeId));
            }
            throw new ApplicationException(ErrorCode.SEATS_NOT_FOUND, Map.of("missingIds", missing));
        }

        List<UUID> unavailableIds = lockedSeats.stream()
                .filter(s -> s.getStatus() != SeatStatus.AVAILABLE)
                .map(Seat::getId)
                .toList();

        if (!unavailableIds.isEmpty()) {
            throw new ApplicationException(ErrorCode.SEAT_ALREADY_BOOKED, Map.of("rejectedSeatIds", unavailableIds));
        }
    }
}
