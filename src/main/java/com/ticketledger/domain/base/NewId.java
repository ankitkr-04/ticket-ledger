package com.ticketledger.domain.base;

import java.util.UUID;

import com.fasterxml.uuid.Generators;
import com.fasterxml.uuid.NoArgGenerator;

/**
 * Makes the IDs of our rows. All come from one generator, because only that keeps their order within a millisecond, and
 * lists are sorted by ID.
 */
public final class NewId {

    private static final NoArgGenerator GENERATOR = Generators.timeBasedEpochGenerator();

    private NewId() {}

    public static UUID next() {
        return GENERATOR.generate();
    }
}
