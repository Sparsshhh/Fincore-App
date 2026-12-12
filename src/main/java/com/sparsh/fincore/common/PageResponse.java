package com.sparsh.fincore.common;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

/** A stable JSON shape for paginated lists, instead of serialising Spring's page object directly. */
public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    /**
     * The one place a client's page and size become a query, used by every list endpoint.
     * The page size is defaulted and capped, and a negative page number is treated as 0.
     * A page whose first row would lie past Integer.MAX_VALUE is refused with a 400: the database offset is
     * page * size and Spring Data only accepts an int, so it used to throw and the client got a 500
     * (decision 0029). The multiplication is done in long, so it cannot wrap around either.
     */
    public static PageRequest pageRequest(int page, int size, Sort sort) {
        int pageNumber = Math.max(0, page);
        int pageSize = clampSize(size);
        if ((long) pageNumber * pageSize > Integer.MAX_VALUE) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "page: too large");
        }
        return PageRequest.of(pageNumber, pageSize, sort);
    }

    /** The one rule for a page size, shared with the cursor lists: at least 1, at most MAX_SIZE. */
    public static int clampSize(int size) {
        return Math.min(MAX_SIZE, Math.max(1, size));
    }

    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }
}
