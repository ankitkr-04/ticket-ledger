package com.ticketledger.security;

import java.util.List;

import org.jspecify.annotations.Nullable;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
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
        return toUserDetails(find(email));
    }

    /** Spring calls this after a login whose hash was made with an older algorithm. */
    @Override
    @Transactional
    public UserDetails updatePassword(UserDetails details, @Nullable String newHash) {
        User user = find(details.getUsername());
        if (newHash != null) {
            user.setPasswordHash(newHash);
        }
        return toUserDetails(user);
    }

    private User find(String email) {
        return userRepository.findByEmail(email).orElseThrow(() -> new UsernameNotFoundException("User not found"));
    }

    private static UserDetails toUserDetails(User user) {
        return new AuthenticatedUser(
                user.getId(),
                user.getEmail(),
                user.getPasswordHash(),
                user.isVerified(),
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
    }
}
