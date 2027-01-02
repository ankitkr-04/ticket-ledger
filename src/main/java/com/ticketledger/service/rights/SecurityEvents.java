package com.ticketledger.service.rights;

import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.SecurityEvent;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.repository.SecurityEventRepository;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.SecurityEventResponse;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/**
 * Remembers who changed rights, and what looks like an attack. Joins the transaction of the change, so that both are
 * saved or neither.
 */
@Service
@RequiredArgsConstructor
public class SecurityEvents {

    private final SecurityEventRepository repository;

    /**
     * @param actorId who did it, or null for the system and for somebody who is not logged in
     * @param subjectId whom it is about, or null
     * @param detail never a password, code, token, email or address
     */
    @Transactional
    public void record(
            SecurityEventKind kind,
            @Nullable UUID actorId,
            @Nullable UUID subjectId,
            @Nullable UUID theaterId,
            @Nullable String detail) {
        var event = new SecurityEvent();
        event.setKind(kind);
        event.setActorId(actorId);
        event.setSubjectId(subjectId);
        event.setTheaterId(theaterId);
        event.setDetail(detail);
        repository.save(event);
    }

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<SecurityEventResponse> list(@Nullable UUID cursor) {
        List<SecurityEvent> found = repository.findPage(Pages.before(cursor), Pages.LIMIT);
        return Pages.answer(found, SecurityEvent::getId, SecurityEventResponse::fromEntity);
    }
}
