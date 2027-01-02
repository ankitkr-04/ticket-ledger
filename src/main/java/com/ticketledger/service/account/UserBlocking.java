package com.ticketledger.service.account;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.config.properties.AdminProperties;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.SecurityEventKind;
import com.ticketledger.domain.enums.SessionEndReason;
import com.ticketledger.domain.enums.UserRole;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.rights.UserResponse;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.login.SessionService;
import com.ticketledger.service.rights.SecurityEvents;
import com.ticketledger.util.EmailUtil;

import lombok.RequiredArgsConstructor;

/**
 * The owner of the platform keeps a customer out. Tickets that are paid stay valid, and a hold that is not paid runs out
 * by itself.
 */
@Service
@RequiredArgsConstructor
public class UserBlocking {

    private final UserRepository userRepository;
    private final CustomerBookings bookings;
    private final SessionService sessionService;
    private final SecurityEvents securityEvents;
    private final AdminProperties adminProperties;

    /** @return one person or nobody: this is no search through all customers */
    @Transactional(readOnly = true)
    public List<UserResponse> find(String email) {
        return userRepository
                .findByEmail(EmailUtil.normalize(email))
                .filter(this::isPerson)
                .map(this::describe)
                .stream()
                .toList();
    }

    /** Doing it again changes nothing, also not the reason. */
    @Transactional
    public UserResponse disable(UUID userId, String reason, UUID ownerId) {
        User user = lockCustomer(userId);
        if (!user.isDisabled()) {
            user.setDisabledAt(Instant.now());
            user.setDisabledReason(reason);
            sessionService.endAllOfLockedUser(userId, SessionEndReason.ACCOUNT_DISABLED);
            securityEvents.record(SecurityEventKind.ACCOUNT_DISABLED, ownerId, userId, null, null);
        }
        return describe(user);
    }

    /**
     * Doing it again changes nothing. The person has to log in again. Only for customers, because nobody here disables
     * anybody else: an owner who is disabled is the first one of migration V6, whose password is public.
     */
    @Transactional
    public UserResponse enable(UUID userId, UUID ownerId) {
        User user = lockCustomer(userId);
        if (user.isDisabled()) {
            user.setDisabledAt(null);
            user.setDisabledReason(null);
            securityEvents.record(SecurityEventKind.ACCOUNT_ENABLED, ownerId, userId, null, null);
        }
        return describe(user);
    }

    private UserResponse describe(User user) {
        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getRole(),
                user.getDisabledAt(),
                user.getDisabledReason(),
                bookings.countComingTickets(user.getId()));
    }

    private User lockCustomer(UUID userId) {
        userRepository.lockAlsoIfDeleted(userId);
        User user = userRepository
                .findById(userId)
                .filter(this::isPerson)
                .orElseThrow(() -> new ApplicationException(ErrorCode.USER_NOT_FOUND, Map.of("userId", userId)));
        if (user.getRole() != UserRole.CUSTOMER) {
            throw new ApplicationException(ErrorCode.USER_IS_NOT_CUSTOMER);
        }
        return user;
    }

    /** The system user signs entries of the audit log and must stay disabled. */
    private boolean isPerson(User user) {
        return !user.getId().equals(adminProperties.systemUserId());
    }
}
