package com.example.urlshortener.portal;

import java.util.Locale;

/** Name of the downloaded key file: {@code trimme-<name>.env}, with the name made safe for a file system. */
final class KeyFiles {

    private KeyFiles() {
    }

    static String fileName(String keyName) {
        String safe = keyName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("(^-+)|(-+$)", "");
        return "trimme-" + (safe.isEmpty() ? "key" : safe) + ".env";
    }
}
