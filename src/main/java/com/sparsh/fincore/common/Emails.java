package com.sparsh.fincore.common;

import java.util.Locale;

/** One definition of "the same email", used wherever an email is looked up or stored. */
public final class Emails {

    private Emails() {
    }

    /** Trimmed and lowercased. Registration only accepts plain ASCII, so this is exact. */
    public static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }
}
