package com.ticketledger.service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.OwnerProperties;
import com.ticketledger.domain.entity.AdminInvitation;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.AdminInvitationRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.CreateInvitationRequest;
import com.ticketledger.dto.CreatedInvitationResponse;
import com.ticketledger.dto.InvitationResponse;
import com.ticketledger.dto.ListResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.util.CryptoUtil;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/**
 * How somebody becomes an admin: the owner makes a code, and the account that brings it gets the rights. So the owner
 * never has to know which email belongs to whom.
 */
@Service
@RequiredArgsConstructor
public class InvitationService {

    private final AdminInvitationRepository invitationRepository;
    private final TheaterRepository theaterRepository;
    private final UserRepository userRepository;
    private final AdminRightsService adminRightsService;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;
    private final OwnerProperties properties;

    /** With an email the code is made when the mail goes out, and the owner never sees it. */
    @Transactional
    public CreatedInvitationResponse create(CreateInvitationRequest request, UUID ownerId) {
        requireTheaters(request.theaterIds());
        String email = request.email();
        String code = email == null ? CryptoUtil.generateOpaqueToken() : null;

        var invitation = new AdminInvitation();
        invitation.setCodeHash(code == null ? null : CryptoUtil.sha256(code));
        invitation.setTheaterIds(new HashSet<>(request.theaterIds()));
        invitation.setNote(request.note());
        invitation.setCreatedBy(ownerId);
        invitation.setExpiresAt(Instant.now().plus(properties.invitationLifetime()));
        invitationRepository.save(invitation);
        if (email != null) {
            accountMails.writeInvitation(email, invitation.getId());
        }

        record(SecurityEventKind.INVITATION_CREATED, ownerId, null, invitation);
        return new CreatedInvitationResponse(invitation.getId(), code, invitation.getExpiresAt());
    }

    /**
     * @param onlyOpen without those that are accepted, revoked or expired
     * @param cursor the last ID of the page before, or null
     */
    @Transactional(readOnly = true)
    public ListResponse<InvitationResponse> list(boolean onlyOpen, @Nullable UUID cursor) {
        Instant now = Instant.now();
        UUID before = Pages.before(cursor);
        List<AdminInvitation> found = onlyOpen
                ? invitationRepository.findOpenPage(now, before, Pages.LIMIT)
                : invitationRepository.findPage(before, Pages.LIMIT);
        return InvitationResponse.page(found, now);
    }

    /** Revoking it again changes nothing. */
    @Transactional
    public void revoke(UUID invitationId, UUID ownerId) {
        AdminInvitation invitation = invitationRepository
                .findByIdWithLock(invitationId)
                .orElseThrow(() -> new ApplicationException(ErrorCode.INVITATION_NOT_FOUND));
        if (invitation.getAcceptedAt() != null) {
            throw new ApplicationException(ErrorCode.INVITATION_ALREADY_ACCEPTED);
        }
        if (invitation.getRevokedAt() == null) {
            invitation.revoke(ownerId, Instant.now());
            record(SecurityEventKind.INVITATION_REVOKED, ownerId, null, invitation);
        }
    }

    /** Order of locks: the user, the invitation, rows of access, sessions. */
    @Transactional
    public void accept(String code, UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(found -> !found.isDisabled())
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND));
        if (user.getRole() == UserRole.OWNER) {
            throw new ApplicationException(ErrorCode.OWNER_CANNOT_ACCEPT_INVITATION);
        }

        Instant now = Instant.now();
        // One answer for unknown, expired, used, revoked and older than the end of this person's rights, so that nobody
        // learns whether a code once worked.
        AdminInvitation invitation = invitationRepository
                .findByCodeHashWithLock(CryptoUtil.sha256(code))
                .filter(found -> found.isOpen(now) && user.mayAcceptInvitationOf(found.getCreatedAt()))
                .orElseThrow(() -> new ApplicationException(ErrorCode.INVITATION_NOT_FOUND));
        invitation.accept(userId, now);
        record(SecurityEventKind.INVITATION_ACCEPTED, userId, userId, invitation);

        adminRightsService.giveMissing(user, invitation.getTheaterIds(), invitation.getCreatedBy());
        if (user.getRole() == UserRole.CUSTOMER) {
            user.setRole(UserRole.ADMIN);
            user.setLoginMails(true); // An admin decides about this again, with the warning.
            sessionService.endAllOfLockedUser(userId, SessionEndReason.RIGHTS_CHANGED);
        }
    }

    private void requireTheaters(Collection<UUID> theaterIds) {
        Set<UUID> missing = new HashSet<>(theaterIds);
        theaterRepository.findAllVisible(theaterIds).forEach(theater -> missing.remove(theater.getId()));
        if (!missing.isEmpty()) {
            throw new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("missingIds", missing));
        }
    }

    private void record(SecurityEventKind kind, UUID actorId, @Nullable UUID subjectId, AdminInvitation invitation) {
        securityEvents.record(kind, actorId, subjectId, null, "invitation " + invitation.getId());
    }
}
