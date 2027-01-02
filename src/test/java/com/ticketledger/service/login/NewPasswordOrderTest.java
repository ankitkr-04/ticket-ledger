package com.ticketledger.service.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.ticketledger.domain.enums.CodePurpose;
import com.ticketledger.domain.repository.RegistrationRepository;
import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.dto.login.RegisterRequest;
import com.ticketledger.dto.login.ResetPasswordRequest;
import com.ticketledger.service.context.Client;
import com.ticketledger.service.mail.MailBudget;
import com.ticketledger.service.notification.AccountMails;

/** Hashing is slow and the check for leaked passwords waits for the internet, so neither may hold a database connection. */
class NewPasswordOrderTest {

    private static final Client CLIENT = new Client("127.0.0.1", null);
    private static final String PASSWORD = "Secure Pass 12345";

    private final UserRepository userRepository = mock(UserRepository.class);
    private final OneTimeCodes codes = mock(OneTimeCodes.class);
    private final SessionService sessionService = mock(SessionService.class);
    private final LoginLimits loginLimits = mock(LoginLimits.class);
    private final LeakedPasswords leakedPasswords = mock(LeakedPasswords.class);
    private final PasswordEncoder passwordEncoder = mock(PasswordEncoder.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private final NewPasswords newPasswords = new NewPasswords(leakedPasswords, passwordEncoder);
    private final TransactionTemplate transactions = new TransactionTemplate(transactionManager);

    @BeforeEach
    void passwordCanBeHashed() {
        when(passwordEncoder.encode(any())).thenReturn("hash");
    }

    @Test
    void registrationHashesBeforeTheTransaction() {
        when(userRepository.findByEmail(any())).thenReturn(Optional.empty());
        when(codes.open(eq(CodePurpose.REGISTRATION), any(), any())).thenReturn(UUID.randomUUID());
        var service = new RegistrationService(
                userRepository,
                mock(RegistrationRepository.class),
                codes,
                sessionService,
                loginLimits,
                newPasswords,
                mock(MailBudget.class),
                mock(AccountMails.class),
                transactions);

        assertThat(service.register(new RegisterRequest("anna@cinema.test", PASSWORD, null, null), CLIENT))
                .isNotNull();

        var order = inOrder(loginLimits, leakedPasswords, passwordEncoder, transactionManager);
        order.verify(loginLimits).countCodeRequest("anna@cinema.test", CLIENT.address());
        order.verify(leakedPasswords).contains(PASSWORD);
        order.verify(passwordEncoder).encode(PASSWORD);
        order.verify(transactionManager).getTransaction(any());
    }

    @Test
    void resetHashesBeforeTheTransaction() {
        when(loginLimits.guardCode(any(), any()))
                .thenAnswer(
                        call -> call.<Supplier<Optional<?>>>getArgument(1).get().orElseThrow());
        when(codes.use(any(), any(), any())).thenReturn(Optional.empty());
        var service = new ForgottenPasswordService(
                userRepository,
                codes,
                sessionService,
                loginLimits,
                newPasswords,
                mock(MailBudget.class),
                mock(AccountMails.class),
                transactions);
        var request = new ResetPasswordRequest(UUID.randomUUID(), "12345678", PASSWORD);

        assertThatThrownBy(() -> service.reset(request, CLIENT)).isInstanceOf(NoSuchElementException.class);

        var order = inOrder(leakedPasswords, passwordEncoder, transactionManager, codes);
        order.verify(leakedPasswords).contains(PASSWORD);
        order.verify(passwordEncoder).encode(PASSWORD);
        order.verify(transactionManager).getTransaction(any());
        order.verify(codes).use(any(), any(), any());
    }
}
