package com.example.urlshortener.api.dto;

/** Raw values: the service checks that they are strings, so a number gives 400 instead of being coerced. */
public record CreateLinkRequest(Object url, Object alias) {
}
