package com.sparsh.fincore.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.SliceImpl;

class CursorTest {

    private static String base64(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static void assertInvalid(String cursor, int parts) {
        assertThatThrownBy(() -> Cursor.decode(cursor, parts)).as("cursor %s", cursor)
                .isInstanceOf(BusinessException.class)
                .satisfies(e -> {
                    BusinessException b = (BusinessException) e;
                    assertThat(b.getCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(b.getDetails()).containsExactly("cursor: invalid");
                });
    }

    @Test
    void whatIsEncodedIsDecodedBackExactly() {
        assertThat(Cursor.decode(Cursor.encode(42), 1)).containsExactly(42);
        assertThat(Cursor.decode(Cursor.encode(1_796_000_000_123_456L, 98_765), 2))
                .containsExactly(1_796_000_000_123_456L, 98_765);
        assertThat(Cursor.decode(Cursor.encode(0), 1)).containsExactly(0);
    }

    @Test
    void aCursorIsSafeInAUrl_noPlusSlashOrPadding() {
        for (long n = 0; n < 5_000; n += 7) {
            assertThat(Cursor.encode(n * 1_000_003L, n)).matches("[A-Za-z0-9_-]+");
        }
    }

    @Test
    void aMissingOrBlankCursorMeansTheFirstPage() {
        assertThat(Cursor.isAbsent(null)).isTrue();
        assertThat(Cursor.isAbsent("")).isTrue();
        assertThat(Cursor.isAbsent("   ")).isTrue();
        assertThat(Cursor.isAbsent(Cursor.encode(1))).isFalse();
    }

    @Test
    void anythingThatIsNotExactlyWhatEncodeWrote_isRefused() {
        assertInvalid("", 1);
        assertInvalid("not-a-cursor", 1);
        assertInvalid("!!!!", 1);
        assertInvalid(Cursor.encode(1, 2), 1);                  // wrong number of parts
        assertInvalid(Cursor.encode(1), 2);
        assertInvalid(Cursor.encode(1) + "==", 1);              // padding was never written
        assertInvalid(base64("007"), 1);                        // digits, but not the canonical number
        assertInvalid(base64("-1"), 1);                         // negative
        assertInvalid(base64("1.5"), 1);
        assertInvalid(base64("1:"), 2);
        assertInvalid(base64(":1"), 2);
        assertInvalid(base64("1::2"), 3);
        assertInvalid(base64("1 "), 1);
        assertInvalid(base64("99999999999999999999"), 1);       // more than 18 digits cannot be a position
        assertInvalid(base64("١"), 1);                     // an Arabic digit
        assertInvalid("A".repeat(65), 1);                       // too long to be one of ours
        assertInvalid(base64("1".repeat(40)), 1);
    }

    @Test
    void aNextCursorIsOnlyGivenWhenMoreRowsFollow_andPointsAtTheLastRowOfThePage() {
        var more = new SliceImpl<>(List.of(30L, 20L), PageRequest.of(0, 2), true);
        var last = new SliceImpl<>(List.of(10L), PageRequest.of(0, 2), false);
        var empty = new SliceImpl<Long>(List.of(), PageRequest.of(0, 2), false);

        CursorPage<String> first = CursorPage.from(more, n -> "row" + n, Cursor::encode);
        assertThat(first.content()).containsExactly("row30", "row20");
        assertThat(first.size()).isEqualTo(2);
        assertThat(Cursor.decode(first.nextCursor(), 1)).containsExactly(20);

        assertThat(CursorPage.from(last, n -> "row" + n, Cursor::encode).nextCursor()).isNull();
        assertThat(CursorPage.from(empty, n -> "row" + n, Cursor::encode).content()).isEmpty();
        assertThat(CursorPage.from(empty, n -> "row" + n, Cursor::encode).nextCursor()).isNull();
    }

    @Test
    void aPageNumberIsRefusedOnACursorList_soNobodyLoopsOverTheSameFirstPage() {
        for (String page : new String[] {"0", "7", "-1", "abc", "", " ", "\r\n"}) {
            assertThatThrownBy(() -> CursorPage.rejectPageNumber(page)).as("page=%s", page)
                    .isInstanceOf(BusinessException.class).hasMessageContaining("The request is not valid");
        }
        CursorPage.rejectPageNumber(null);   // no page parameter at all: fine
    }
}
