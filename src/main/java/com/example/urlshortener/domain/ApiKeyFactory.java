package com.example.urlshortener.domain;

import java.security.SecureRandom;
import org.springframework.stereotype.Component;

/** Generates API keys: the environment prefix plus 32 random letters and digits. */
@Component
public class ApiKeyFactory {

    static final int RANDOM_LENGTH = 32;
    private static final char[] ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789".toCharArray();

    private final SecureRandom random = new SecureRandom();

    public NewKey create(String prefix) {
        StringBuilder key = new StringBuilder(prefix);
        for (int i = 0; i < RANDOM_LENGTH; i++) {
            key.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        String plain = key.toString();
        return new NewKey(plain, KeyHasher.sha256Hex(plain), plain.substring(plain.length() - 4));
    }

    /** Random letters and digits, for guest names. */
    public String randomToken(int length) {
        StringBuilder token = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            token.append(ALPHABET[random.nextInt(ALPHABET.length)]);
        }
        return token.toString();
    }
}
