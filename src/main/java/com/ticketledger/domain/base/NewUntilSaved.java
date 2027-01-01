package com.ticketledger.domain.base;

import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Transient;

import org.springframework.data.domain.Persistable;

/**
 * For entities that have their ID before their row. Without this, saving a new one would first look for an old row with
 * the same ID.
 *
 * <p>So saving a new object never replaces a row: whoever wants that loads the row and changes it.
 *
 * @param <K> the type of the ID
 */
@MappedSuperclass
public abstract class NewUntilSaved<K> implements Persistable<K> {

    @Transient
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void rememberThatItHasARow() {
        isNew = false;
    }
}
