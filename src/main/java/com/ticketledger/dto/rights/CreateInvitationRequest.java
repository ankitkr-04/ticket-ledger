package com.ticketledger.dto.rights;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.hibernate.validator.constraints.UniqueElements;
import org.jspecify.annotations.Nullable;

import com.ticketledger.util.EmailUtil;

/**
 * @param note for the owner, for example who gets the code
 * @param email gets the code by mail; without it the owner gets the code and passes it on
 */
public record CreateInvitationRequest(
        @NotEmpty(message = "At least one theatre must be named") @Size(max = 20, message = "At most 20 theatres can be named") @UniqueElements(message = "Each theatre may be named only once")
        List<@NotNull UUID> theaterIds,

        @Size(max = 200, message = "Note must have at most 200 characters") @Nullable String note,

        @Email(message = "Invalid email format") @Size(max = 254, message = "Email must have at most 254 characters") @Nullable String email) {

    public CreateInvitationRequest {
        email = EmailUtil.normalize(email);
    }
}
