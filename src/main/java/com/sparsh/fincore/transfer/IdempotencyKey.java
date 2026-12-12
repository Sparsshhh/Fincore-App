package com.sparsh.fincore.transfer;

import com.sparsh.fincore.common.BusinessException;
import com.sparsh.fincore.common.ErrorCode;
import java.util.regex.Pattern;

/** The Idempotency-Key header of every endpoint that moves money: its description and its one validation rule. */
final class IdempotencyKey {

    /** For the OpenAPI document. */
    static final String DESCRIPTION =
            "Unique per request, 1 to 64 characters from letters, digits, hyphen and underscore (a UUID is "
                    + "recommended). Retrying with the same key never moves money twice.";

    /** 1 to 64 characters: letters, digits, hyphen, underscore. A UUID is the recommended value. */
    private static final Pattern FORMAT = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private IdempotencyKey() {
    }

    /** The key itself, or a 400 if it is missing or malformed. */
    static String require(String key) {
        if (key == null || !FORMAT.matcher(key).matches()) {
            throw new BusinessException(ErrorCode.IDEMPOTENCY_KEY_INVALID);
        }
        return key;
    }
}
