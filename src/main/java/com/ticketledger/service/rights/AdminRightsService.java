package com.ticketledger.service.rights;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.domain.entity.AdminTheaterAccess;
import com.ticketledger.domain.entity.Theater;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.AdminInvitationRepository;
import com.ticketledger.domain.repository.AdminTheaterAccessRepository;
import com.ticketledger.domain.repository.TheaterRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.common.ListResponse;
import com.ticketledger.dto.rights.AdminResponse;
import com.ticketledger.dto.rights.AdminResponse.TheaterName;
import com.ticketledger.dto.rights.InvitationResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.notification.AccountMails;
import com.ticketledger.util.Pages;

import lombok.RequiredArgsConstructor;

/**
 * Who may act in which theatre. Whoever changes the rights of a user locks the user row first, then rows of access,
 * then sessions.
 */
@Service
@RequiredArgsConstructor
public class AdminRightsService {

    private final UserRepository userRepository;
    private final TheaterRepository theaterRepository;
    private final AdminTheaterAccessRepository accessRepository;
    private final AdminInvitationRepository invitationRepository;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AccountMails accountMails;
    private final AdminProperties adminProperties;

    /** @param cursor the last ID of the page before, or null */
    @Transactional(readOnly = true)
    public ListResponse<AdminResponse> listAdmins(@Nullable UUID cursor) {
        List<User> admins = userRepository.findPageWithout(
                UserRole.ADMIN, adminProperties.systemUserId(), Pages.before(cursor), Pages.LIMIT);
        Map<UUID, List<TheaterName>> theaters =
                accessRepository
                        .findActiveWithTheater(admins.stream().map(User::getId).toList())
                        .stream()
                        .collect(Collectors.groupingBy(
                                access -> access.getUser().getId(),
                                Collectors.mapping(
                                        access -> new TheaterName(
                                                access.getTheater().getId(),
                                                access.getTheater().getName()),
                                        Collectors.toList())));
        return Pages.answer(
                admins,
                User::getId,
                admin -> new AdminResponse(
                        admin.getId(),
                        admin.getEmail(),
                        admin.getFullName(),
                        theaters.getOrDefault(admin.getId(), List.of())));
    }

    /** Giving it again changes nothing. */
    @Transactional
    public void give(UUID theaterId, UUID userId, UUID ownerId) {
        User user = lockUser(userId);
        if (user.getRole() != UserRole.ADMIN && !userId.equals(ownerId)) {
            throw new ApplicationException(ErrorCode.USER_IS_NOT_ADMIN);
        }
        requireTheater(theaterRepository.findVisibleId(theaterId).isPresent(), theaterId);
        giveMissing(user, Set.of(theaterId), ownerId);
    }

    /** Taking it again changes nothing. Otherwise older invitations of this person end too, also for other theatres. */
    @Transactional
    public void take(UUID theaterId, UUID userId, UUID ownerId) {
        User user = lockUser(userId);
        // Also if it is hidden: the person could still pay money back there.
        requireTheater(theaterRepository.existsById(theaterId), theaterId);
        accessRepository.findActiveOfUser(userId).stream()
                .filter(access -> access.getTheater().getId().equals(theaterId))
                .forEach(access -> {
                    revoke(access, userId, ownerId);
                    user.setRightsEndedAt(Instant.now());
                    accountMails.writeRightsTaken(user.getEmail(), access.getTheater());
                });
    }

    /**
     * The person becomes a customer again. What they did as an admin stays in the audit log.
     *
     * @return the invitations that are still open. They do not work for this person any more, but for every other
     *     account.
     */
    @Transactional
    public ListResponse<InvitationResponse> removeAdmin(UUID userId, UUID ownerId) {
        User user = lockUser(userId);
        if (user.getRole() != UserRole.ADMIN) {
            throw new ApplicationException(ErrorCode.USER_IS_NOT_ADMIN);
        }
        user.setRole(UserRole.CUSTOMER);
        user.setRightsEndedAt(Instant.now());
        accessRepository.findActiveOfUser(userId).forEach(access -> revoke(access, userId, ownerId));
        sessionService.endAllOfLockedUser(userId, SessionEndReason.RIGHTS_CHANGED);
        securityEvents.record(SecurityEventKind.ADMIN_REMOVED, ownerId, userId, null, null);
        accountMails.writeNoLongerAdmin(user.getEmail());

        Instant now = Instant.now();
        return InvitationResponse.page(invitationRepository.findPage(true, now, Pages.before(null), Pages.LIMIT), now);
    }

    /** The caller holds the lock on the user. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void giveMissing(User user, Collection<UUID> theaterIds, UUID givenBy) {
        Set<UUID> existing = accessRepository.findActiveOfUser(user.getId()).stream()
                .map(access -> access.getTheater().getId())
                .collect(Collectors.toSet());
        var given = new ArrayList<Theater>();
        for (Theater theater : theaterRepository.findAllVisible(theaterIds)) {
            if (existing.contains(theater.getId())) {
                continue;
            }
            var access = new AdminTheaterAccess();
            access.setUser(user);
            access.setTheater(theater);
            access.setGrantedBy(givenBy);
            accessRepository.save(access);
            securityEvents.record(SecurityEventKind.ACCESS_GIVEN, givenBy, user.getId(), theater.getId(), null);
            given.add(theater);
        }
        if (!given.isEmpty()) {
            accountMails.writeRightsGiven(user.getEmail(), given);
        }
    }

    private void revoke(AdminTheaterAccess access, UUID userId, UUID ownerId) {
        access.revoke(ownerId, Instant.now());
        securityEvents.record(
                SecurityEventKind.ACCESS_TAKEN,
                ownerId,
                userId,
                access.getTheater().getId(),
                null);
    }

    /** The system user does not exist for the owner: it signs entries of the audit log and must stay as it is. */
    private User lockUser(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        return userRepository
                .findById(userId)
                .filter(user -> !user.getId().equals(adminProperties.systemUserId()))
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND, Map.of("userId", userId)));
    }

    private static void requireTheater(boolean exists, UUID theaterId) {
        if (!exists) {
            throw new ApplicationException(ErrorCode.THEATER_NOT_FOUND, Map.of("missingIds", List.of(theaterId)));
        }
    }
}
