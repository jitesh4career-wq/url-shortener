package com.example.urlshortener.domain;

import java.util.ArrayList;
import java.util.List;

/** Rules for a new portal password. */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 12;

    private PasswordPolicy() {
    }

    /** Returns the reasons the password is refused; empty when it is accepted. */
    public static List<String> check(String password, String confirmation, String temporaryPassword) {
        List<String> problems = new ArrayList<>();
        if (password == null || password.length() < MIN_LENGTH) {
            problems.add("The new password must have at least " + MIN_LENGTH + " characters.");
        }
        if (password != null && password.equals(temporaryPassword)) {
            problems.add("The new password must not be the temporary password.");
        }
        if (password == null || !password.equals(confirmation)) {
            problems.add("The two passwords are not the same.");
        }
        return List.copyOf(problems);
    }
}
