package com.sparsh.fincore.common;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Slice;

/**
 * One page of a list that is read newest-first and continued with a cursor, instead of page numbers (decision 0033).
 * <p>
 * Why not page numbers: "page 500" makes the database count and skip 10,000 rows to find where to start, so deep pages
 * get slower and slower, and a row added while the client is paging shifts every later page, so a client sees a row twice
 * or misses one. A cursor starts exactly after the last row seen, using the index, so every page costs the same and the
 * list never repeats or skips. The price: no "jump to page 500" and no total count (a COUNT over a long history is
 * itself the slow part), only "the next page".
 *
 * @param content    the rows, newest first
 * @param size       the page size that was used (after defaulting and capping)
 * @param nextCursor pass this as `cursor` to get the next page; null when this was the last page
 */
public record CursorPage<T>(List<T> content, int size, String nextCursor) {

    public static final String CURSOR_DESCRIPTION =
            "Opaque position from the previous response's nextCursor. Leave it out for the newest rows.";

    /** `cursorOf` writes the position of a row; it is applied to the last row only, and only if more rows follow. */
    public static <E, T> CursorPage<T> from(Slice<E> slice, Function<E, T> mapper, Function<E, String> cursorOf) {
        List<E> rows = slice.getContent();
        String next = slice.hasNext() && !rows.isEmpty() ? cursorOf.apply(rows.get(rows.size() - 1)) : null;
        return new CursorPage<>(rows.stream().map(mapper).toList(), slice.getSize(), next);
    }

    /**
     * Page numbers are gone from the cursor lists. A client that still sends one must be told so, because ignoring it
     * would answer the newest page every time and a client looping over page=0,1,2... would never reach the end.
     * The parameter is read as text so that ANY value is refused, even an empty or blank one (a number type would turn
     * "page=%20" into "no page" and let it through).
     */
    public static void rejectPageNumber(String page) {
        if (page != null) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "page: not supported on this list, use cursor");
        }
    }
}
