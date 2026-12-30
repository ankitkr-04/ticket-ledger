package com.ticketledger.domain.event;

import java.util.UUID;

/** A new mail is in the table and can be sent after the commit. */
public record MailWaitingEvent(UUID mailId) {}
