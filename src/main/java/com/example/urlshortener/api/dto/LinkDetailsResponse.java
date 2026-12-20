package com.example.urlshortener.api.dto;

public record LinkDetailsResponse(String code, String shortUrl, String url, String createdAt, long clickCount) {
}
