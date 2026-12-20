package com.example.urlshortener.domain;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/** Random 7-character codes from [A-Za-z0-9]; not sequential and not derived from the URL. */
@Component
public class CodeGenerator {

    public static final int LENGTH = 7;

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    private final SecureRandom random = new SecureRandom();

    public String next() {
        char[] chars = new char[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            chars[i] = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
        }
        return new String(chars);
    }
}
