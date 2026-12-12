package com.sparsh.fincore.transfer;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class RequestHasherTest {

    private static String hash(TransactionType type, long from, long to, String amount, String currency) {
        return RequestHasher.hash(type, from, to, new BigDecimal(amount), currency);
    }

    @Test
    void isSixtyFourLowercaseHexCharacters() {
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10", "INR")).matches("[0-9a-f]{64}");
    }

    @Test
    void equalAmountsHashEqually_whateverTheirScale() {
        String ten = hash(TransactionType.TRANSFER, 2, 3, "10", "INR");
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10.0", "INR")).isEqualTo(ten);
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10.00", "INR")).isEqualTo(ten);
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10.0000", "INR")).isEqualTo(ten);
    }

    @Test
    void anyChangedField_changesTheHash() {
        String base = hash(TransactionType.TRANSFER, 2, 3, "10", "INR");
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10.01", "INR")).isNotEqualTo(base);
        assertThat(hash(TransactionType.DEPOSIT, 2, 3, "10", "INR")).isNotEqualTo(base);
        assertThat(hash(TransactionType.TRANSFER, 3, 3, "10", "INR")).isNotEqualTo(base);
        assertThat(hash(TransactionType.TRANSFER, 2, 4, "10", "INR")).isNotEqualTo(base);
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10", "USD")).isNotEqualTo(base);
    }

    @Test
    void swappingSenderAndReceiver_changesTheHash() {
        assertThat(hash(TransactionType.TRANSFER, 2, 3, "10", "INR"))
                .isNotEqualTo(hash(TransactionType.TRANSFER, 3, 2, "10", "INR"));
    }
}
