package com.ticketledger.service.login;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.entity.OneTimeCode;
import com.ticketledger.domain.entity.Registration;
import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.RegistrationRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.AuthResponse;
import com.ticketledger.dto.login.ConfirmRegistrationRequest;
import com.ticketledger.dto.login.RegisterRequest;
import com.ticketledger.exception.ApplicationException;
import com.ticketledger.exception.ErrorCode;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;

import lombok.RequiredArgsConstructor;

/**
 * Makes accounts, but only for people who can read the mailbox. Until then there is no user, and nobody learns whether
 * an email has an account already: only its mailbox is told.
 */
@Service
@RequiredArgsConstructor
public class RegistrationService {

    private final UserRepository userRepository;
    private final RegistrationRepository registrationRepository;
    private final OneTimeCodes codes;
    private final SessionService sessionService;
    private final LoginLimits loginLimits;
    private final NewPasswords newPasswords;
    private final MailBudget mailBudget;
    private final AccountMails accountMails;
    private final TransactionTemplate transactionTemplate;

    /**
     * Does the same work whether the email has an account or not. Otherwise the time of the answer would tell it.
     *
     * @return the ID that has to come back together with the code
     */
    public UUID register(RegisterRequest request, Client client) {
        loginLimits.countCodeRequest(request.email(), client.address());
        String passwordHash = newPasswords.hash(request.password());

        return transactionTemplate.execute(status -> {
            mailBudget.requireRoomFor(CodePurpose.REGISTRATION, client.address());
            UUID owner =
                    userRepository.findByEmail(request.email()).map(User::getId).orElse(null);
            UUID id = codes.open(CodePurpose.REGISTRATION, request.email(), owner);

            var registration = new Registration();
            registration.setId(id);
            registration.setPasswordHash(passwordHash);
            registration.setFullName(request.fullName());
            registration.setProfileImageUrl(request.profileImageUrl());
            registrationRepository.save(registration);

            sendMail(id, request.email(), owner != null);
            return id;
        });
    }

    /** Says nothing about an ID that is unknown or used: the caller answers the same in every case. */
    public void sendAgain(UUID registrationId, Client client) {
        Optional<OneTimeCode> found = codes.find(registrationId, CodePurpose.REGISTRATION);
        loginLimits.countCodeRequest(found.map(OneTimeCode::getEmail).orElse(null), client.address());

        transactionTemplate.executeWithoutResult(status -> {
            mailBudget.requireRoomFor(CodePurpose.REGISTRATION, client.address());
            found.filter(code -> code.getUsedAt() == null)
                    .ifPresent(code -> sendMail(code.getId(), code.getEmail(), code.getUserId() != null));
        });
    }

    /** Creates the user and logs in. */
    public AuthResponse confirm(ConfirmRegistrationRequest request, Client client) {
        return loginLimits.guardCode(
                client.address(),
                () -> transactionTemplate.execute(
                        status -> codes.use(request.registrationId(), CodePurpose.REGISTRATION, request.code())
                                .map(code -> sessionService.open(createUser(code), client.device()))));
    }

    private void sendMail(UUID registrationId, String email, boolean hasAccount) {
        if (hasAccount) {
            accountMails.writeAccountExists(email);
        } else {
            accountMails.writeRegistrationCode(email, registrationId);
        }
    }

    private UUID createUser(OneTimeCode code) {
        Registration registration =
                registrationRepository.findById(code.getId()).orElseThrow();
        if (userRepository.existsByEmail(code.getEmail())) {
            throw new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS);
        }

        var user = new User();
        user.setEmail(code.getEmail());
        user.setEmailVerifiedAt(Instant.now());
        user.setPasswordHash(registration.getPasswordHash());
        user.setFullName(registration.getFullName());
        user.setProfileImageUrl(registration.getProfileImageUrl());
        registrationRepository.delete(registration);
        try {
            return userRepository.saveAndFlush(user).getId();
        } catch (DataIntegrityViolationException e) {
            // Another registration for the same email was confirmed at the same moment.
            throw new ApplicationException(ErrorCode.EMAIL_ALREADY_EXISTS, "The email was taken meanwhile", e);
        }
    }
}
