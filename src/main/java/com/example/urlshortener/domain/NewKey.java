package com.example.urlshortener.domain;

/**
 * A freshly generated API key. The plain key exists only in this object and on the one page that shows it.
 *
 * @param plainKey the full key, shown once
 * @param hash     SHA-256 hex of the key, the only form that is stored
 * @param last4    last four characters, for display
 */
public record NewKey(String plainKey, String hash, String last4) {

    @Override
    public String toString() {
        return "NewKey[last4=" + last4 + "]";
    }
}
