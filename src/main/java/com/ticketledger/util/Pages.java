package com.ticketledger.util;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Limit;

import com.ticketledger.dto.common.ListResponse;

/** Lists with the newest first, in pages. The cursor is the last ID of the page before. */
public final class Pages {

    private static final int SIZE = 100;

    /** One more than a page, to see whether there is another one. */
    public static final Limit LIMIT = Limit.of(SIZE + 1);

    /** Comes after every other ID, so the first page needs no query of its own. */
    private static final UUID HIGHEST_ID = new UUID(-1, -1);

    private Pages() {
        throw new UnsupportedOperationException("Utility class cannot be instantiated");
    }

    public static UUID before(@Nullable UUID cursor) {
        return cursor != null ? cursor : HIGHEST_ID;
    }

    /** @param found what a query with {@link #LIMIT} has found */
    public static <E, R> ListResponse<R> answer(List<E> found, Function<E, UUID> id, Function<E, R> toResponse) {
        return answerWithCursor(found, row -> id.apply(row).toString(), toResponse);
    }

    /** For a list in another order, whose cursor has to say more than an ID. */
    public static <E, R> ListResponse<R> answerWithCursor(
            List<E> found, Function<E, String> cursor, Function<E, R> toResponse) {
        List<E> page = found.subList(0, Math.min(SIZE, found.size()));
        String next = found.size() > SIZE ? cursor.apply(page.getLast()) : null;
        return new ListResponse<>(page.stream().map(toResponse).toList(), next);
    }
}
