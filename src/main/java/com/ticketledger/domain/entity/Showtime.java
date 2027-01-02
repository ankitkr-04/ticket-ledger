package com.ticketledger.domain.entity;

import java.time.Instant;
import java.util.Map;

import jakarta.persistence.*;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.SoftDeletableEntity;
import com.ticketledger.domain.enums.MovieFormat;
import com.ticketledger.domain.enums.ShowCancelReason;
import com.ticketledger.domain.enums.ShowtimeStatus;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "showtimes")
@Getter
@Setter
@NoArgsConstructor
public class Showtime extends SoftDeletableEntity {

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "movie_id", nullable = false)
    private Movie movie;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "screen_id", nullable = false)
    private Screen screen;

    @Column(name = "start_time", nullable = false)
    private Instant startTime;

    @Column(name = "end_time", nullable = false)
    private Instant endTime;

    /** When the next show may begin: the end and the break of the cinema. */
    @Column(name = "free_at", nullable = false)
    private Instant freeAt;

    @Column(nullable = false, length = 50)
    private String language;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MovieFormat format;

    /** How long seats stay reserved while the customer pays. Null: the setting of the platform counts. */
    @Column(name = "hold_minutes")
    private @Nullable Integer holdMinutes;

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "showtime_status")
    @JdbcTypeCode(SqlTypes.NAMED_ENUM)
    private ShowtimeStatus status = ShowtimeStatus.DRAFT;

    /** There exactly if the show is cancelled, like the reason. */
    @Column(name = "cancelled_at")
    private @Nullable Instant cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancel_reason", length = 500)
    private @Nullable ShowCancelReason cancelReason;

    /** In the words of an admin, so it must never reach a customer. */
    @Column(name = "cancel_note", length = 500)
    private @Nullable String cancelNote;

    /** Status, time and reason belong together, and the database checks it. */
    public void cancel(ShowCancelReason reason, @Nullable String note) {
        status = ShowtimeStatus.CANCELLED;
        cancelledAt = Instant.now();
        cancelReason = reason;
        cancelNote = note;
    }

    public boolean isCancelled() {
        return status == ShowtimeStatus.CANCELLED;
    }

    public boolean isBookable() {
        return status == ShowtimeStatus.ACTIVE && !isHidden() && !hasStarted();
    }

    public boolean hasStarted() {
        return startTime.isBefore(Instant.now());
    }

    /** Nothing about it changes any more: its customers were told, and the screen may have another show. */
    public void requireNotCancelled() {
        if (isCancelled()) {
            throw new ApplicationException(ErrorCode.SHOWTIME_ALREADY_CANCELLED);
        }
    }

    public void checkBookable() {
        // A customer hears nothing of a draft, and nothing of a show that was deleted.
        if (isHidden() || status == ShowtimeStatus.DRAFT) {
            throw new ApplicationException(ErrorCode.SHOWTIME_NOT_FOUND, Map.of("showtimeId", getId()));
        }

        if (this.status != ShowtimeStatus.ACTIVE) {
            throw new ApplicationException(ErrorCode.SHOWTIME_CLOSED, Map.of("currentStatus", status));
        }

        if (hasStarted()) {
            throw new ApplicationException(ErrorCode.SHOWTIME_STARTED, Map.of("startTime", startTime));
        }
    }
}
