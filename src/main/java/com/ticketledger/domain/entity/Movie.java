package com.ticketledger.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.base.SoftDeletableEntity;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Represents a movie available for scheduling.
 */
@Entity
@Table(name = "movies")
@Getter
@Setter
@NoArgsConstructor
public class Movie extends SoftDeletableEntity {

    @Column(nullable = false, length = 255)
    private String title;

    @Column(name = "duration_minutes", nullable = false)
    private int durationMinutes;

    @Column(columnDefinition = "TEXT")
    private @Nullable String description;

    @Column(name = "thumbnail_url", columnDefinition = "TEXT")
    private @Nullable String thumbnailUrl;

    @Column(length = 100)
    private @Nullable String genre;

    @Column(length = 50)
    private @Nullable String language;

    /** As the country writes it, for example "UA 13+". */
    @Column(name = "age_rating", length = 20)
    private @Nullable String ageRating;
}
