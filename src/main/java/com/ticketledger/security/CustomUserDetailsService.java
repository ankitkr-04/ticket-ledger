package com.ticketledger.security;

import java.util.Optional;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsPasswordService;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ticketledger.domain.entity.User;
import com.ticketledger.domain.repository.UserRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
public class CustomUserDetailsService implements UserDetailsService, UserDetailsPasswordService {

    private final UserRepository userRepository;

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String email) {
        return userRepository
                .findByEmail(email)
                // Without a password it is like no account: Spring then checks one that never fits, which takes as
                // long.
                .flatMap(CustomUserDetailsService::toAccount)
                .orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    /** Spring calls this after a login whose hash was made with an older algorithm. */
    @Override
    @Transactional
    public UserDetails updatePassword(UserDetails details, @Nullable String newHash) {
        Account checked = (Account) details;
        if (newHash == null) {
            return checked;
        }
        // Nothing changes if the password was changed since it was checked.
        userRepository.replacePasswordHash(checked.getId(), checked.getPasswordHash(), newHash);
        return new Account(checked.getId(), checked.getUsername(), newHash, checked.isEnabled());
    }

    private static Optional<Account> toAccount(User user) {
        return Optional.ofNullable(user.getPasswordHash())
                .map(hash -> new Account(user.getId(), user.getEmail(), hash, user.mayLogIn()));
    }
}
