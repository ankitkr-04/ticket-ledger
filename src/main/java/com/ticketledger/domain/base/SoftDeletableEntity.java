package com.ticketledger.domain.base;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Version;

import org.jspecify.annotations.Nullable;

import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@MappedSuperclass
@Getter
@Setter
@NoArgsConstructor
public abstract class SoftDeletableEntity extends BaseEntity {

    @Version
    @Column(name = "version", nullable = false)
    private Long version = 0L;

    @Column(name = "deleted_at")
    private @Nullable Instant deletedAt;

    /** Hidden rows stay, because old bookings and refunds need them. Whoever shows or sells something leaves them out. */
    public boolean isHidden() {
        return deletedAt != null;
    }

    public void hide() {
        deletedAt = Instant.now();
    }

    /** Call it after the row is locked, so that of two people who changed the same version only one wins. */
    public void requireVersion(long seenByClient) {
        if (version != seenByClient) {
            throw new ApplicationException(ErrorCode.VERSION_OUTDATED);
        }
    }

    /** For a change in rows that belong to this one: Hibernate raises the version only if a field here has changed. */
    public void raiseVersion() {
        setUpdatedAt(Instant.now());
    }
}
