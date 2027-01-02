package com.ticketledger.service.report;

import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import com.ticketledger.domain.repository.UserRepository;
import com.ticketledger.domain.repository.UserRepository.Person;
import com.ticketledger.dto.booking.AdminBookingResponse.Customer;
import com.ticketledger.dto.common.Actor;
import com.ticketledger.dto.common.CustomerName;

/**
 * The names behind the user IDs of an answer. Hibernate hides deleted users, so a join would lose their rows. Here
 * somebody who is not found is deleted.
 */
record People(Map<UUID, Person> notDeleted) {

    /** One query, and none for no IDs. */
    static People find(UserRepository repository, Collection<UUID> ids) {
        Set<UUID> distinct = new HashSet<>(ids);
        return new People(
                distinct.isEmpty()
                        ? Map.of()
                        : repository.findPeople(distinct).stream()
                                .collect(Collectors.toMap(Person::id, Function.identity())));
    }

    CustomerName customerName(UUID id) {
        Person person = notDeleted.get(id);
        return new CustomerName(nameOf(person), person == null);
    }

    Customer customer(UUID id) {
        Person person = notDeleted.get(id);
        return new Customer(nameOf(person), person == null ? null : person.email(), person == null);
    }

    Actor actor(UUID id) {
        Person person = notDeleted.get(id);
        return new Actor(id, nameOf(person), person == null);
    }

    private static @Nullable String nameOf(@Nullable Person person) {
        return person == null ? null : person.fullName();
    }
}
