package com.example.urlshortener.api.dto;

public record CreateLinkResponse(String code, String shortUrl, String url, String createdAt) {
}
