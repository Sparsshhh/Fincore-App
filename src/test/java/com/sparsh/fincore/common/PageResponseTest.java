package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

class PageResponseTest {

    private static final Sort SORT = Sort.by("id");

    @Test
    void sizeIsDefaultedAndCapped_andANegativePageIsTheFirstPage() {
        assertThat(PageResponse.pageRequest(-1, 0, SORT)).isEqualTo(PageRequest.of(0, 1, SORT));
        assertThat(PageResponse.pageRequest(Integer.MIN_VALUE, Integer.MIN_VALUE, SORT)).isEqualTo(PageRequest.of(0, 1, SORT));
        assertThat(PageResponse.pageRequest(3, Integer.MAX_VALUE, SORT)).isEqualTo(PageRequest.of(3, 100, SORT));
    }

    @Test
    void theLastPageWhoseOffsetFitsInAnInt_isAccepted_andTheNextOneIsRefused() {
        for (int size : new int[]{1, 2, 7, 20, 99, 100}) {
            int lastPage = Integer.MAX_VALUE / size;

            assertThat(PageResponse.pageRequest(lastPage, size, SORT).getOffset()).isLessThanOrEqualTo(Integer.MAX_VALUE);
            if (lastPage < Integer.MAX_VALUE) {
                assertRefused(lastPage + 1, size);
            }
        }
        assertRefused(Integer.MAX_VALUE, 100);
        assertRefused(Integer.MAX_VALUE, Integer.MAX_VALUE);   // the size is capped first, then the check runs
    }

    private static void assertRefused(int page, int size) {
        assertThatThrownBy(() -> PageResponse.pageRequest(page, size, SORT))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(e.getDetails()).containsExactly("page: too large");
                });
    }
}
