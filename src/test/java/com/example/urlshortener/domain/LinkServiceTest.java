package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.urlshortener.config.AppProperties;
import com.example.urlshortener.config.PortalProperties;
import com.example.urlshortener.persistence.LinkCache;
import com.example.urlshortener.persistence.LinkRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LinkServiceTest {

    private static final UUID CLIENT = UUID.randomUUID();
    private static final UUID OTHER = UUID.randomUUID();
    private static final String URL = "https://example.com/page";

    private final LinkRepository links = mock(LinkRepository.class);
    private final LinkCache cache = mock(LinkCache.class);
    private final CodeGenerator generator = mock(CodeGenerator.class);
    private final ClickService clicks = mock(ClickService.class);
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final LinkService service = new LinkService(links, cache, generator, clicks, registry,
            new AppProperties("sandbox", "https://trimme.test"),
            new PortalProperties(new PortalProperties.Admin("", ""), new PortalProperties.Accounts("admin123"),
                    new PortalProperties.Keys(Duration.ofDays(7)), new PortalProperties.Guest(true, Duration.ofHours(2), 1, 2, 10, "")));

    @Test
    void createsWithAGeneratedCodeAndFillsTheCache() {
        when(generator.next()).thenReturn("abc1234");
        when(links.insert(eq("abc1234"), eq(CLIENT), eq(URL), any())).thenReturn(true);
        LinkRow row = service.create(CLIENT, URL, null);
        assertThat(row.code()).isEqualTo("abc1234");
        assertThat(row.clickCount()).isZero();
        verify(cache).putActive("abc1234", URL);
        assertThat(registry.counter("urls.shortened").count()).isEqualTo(1);
    }

    @Test
    void retriesOnCollisionAndGivesUpAfterFiveAttempts() {
        when(generator.next()).thenReturn("aaaaaaa", "bbbbbbb");
        when(links.insert(eq("aaaaaaa"), any(), anyString(), any())).thenReturn(false);
        when(links.insert(eq("bbbbbbb"), any(), anyString(), any())).thenReturn(true);
        assertThat(service.create(CLIENT, URL, null).code()).isEqualTo("bbbbbbb");
        assertThat(registry.counter("urls.code.collisions").count()).isEqualTo(1);

        when(links.insert(eq("bbbbbbb"), any(), anyString(), any())).thenReturn(false);
        assertThatThrownBy(() -> service.create(CLIENT, URL, null))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(503));
    }

    @Test
    void aTakenAliasGives409() {
        when(links.insert(eq("my-alias"), any(), anyString(), any())).thenReturn(false);
        assertThatThrownBy(() -> service.create(CLIENT, URL, "my-alias"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(409));
        verify(cache, never()).putActive(anyString(), anyString());
    }

    @Test
    void invalidInputGives400WithEveryFieldError() {
        assertThatThrownBy(() -> service.create(CLIENT, 42, 7))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(400));
        assertThatThrownBy(() -> service.create(CLIENT, "javascript:alert(1)", null)).isInstanceOf(ApiException.class);
        verify(links, never()).insert(anyString(), any(), anyString(), any());
    }

    @Test
    void aCacheFailureDoesNotFailTheCreate() {
        when(links.insert(eq("my-alias"), any(), anyString(), any())).thenReturn(true);
        doThrow(new IllegalStateException("redis down")).when(cache).putActive(anyString(), anyString());
        assertThat(service.create(CLIENT, URL, "my-alias").code()).isEqualTo("my-alias");
    }

    @Test
    void guestsAreCappedButNormalClientsAreNot() {
        when(links.countActive(CLIENT)).thenReturn(2L);
        assertThatThrownBy(() -> service.create(CLIENT, URL, "g-alias", true))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(429));
        when(links.insert(eq("g-alias"), any(), anyString(), any())).thenReturn(true);
        assertThat(service.create(CLIENT, URL, "g-alias", false).code()).isEqualTo("g-alias");
    }

    @Test
    void detailsFlushClicksAndHideOtherClientsLinks() {
        when(links.find("abc1234")).thenReturn(Optional.of(row(null, true)));
        assertThat(service.details(CLIENT, "abc1234").code()).isEqualTo("abc1234");
        verify(clicks).flush();
        assertThatThrownBy(() -> service.details(OTHER, "abc1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(404));
    }

    @Test
    void detailsOfADeletedLinkGive410() {
        when(links.find("abc1234")).thenReturn(Optional.of(row(Instant.now(), true)));
        assertThatThrownBy(() -> service.details(CLIENT, "abc1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(410));
    }

    @Test
    void deleteWritesTheGoneMarker() {
        when(links.softDelete("abc1234", CLIENT)).thenReturn(true);
        service.delete(CLIENT, "abc1234");
        verify(cache).putGone("abc1234");
        verify(links).markPurged("abc1234");
    }

    @Test
    void deletingTwiceGives410AndRetriesAPendingPurge() {
        when(links.softDelete("abc1234", CLIENT)).thenReturn(false);
        when(links.find("abc1234")).thenReturn(Optional.of(row(Instant.now(), false)));
        assertThatThrownBy(() -> service.delete(CLIENT, "abc1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(410));
        verify(cache).putGone("abc1234");
    }

    @Test
    void deleteAnswers503WhenTheCacheCannotBePurged() {
        when(links.softDelete("abc1234", CLIENT)).thenReturn(true);
        doThrow(new IllegalStateException("redis down")).when(cache).putGone("abc1234");
        assertThatThrownBy(() -> service.delete(CLIENT, "abc1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(503));
        verify(cache, times(2)).putGone("abc1234");
        verify(links, never()).markPurged("abc1234");
    }

    @Test
    void reconcilePurgesWritesPendingGoneMarkersAndToleratesRedisErrors() {
        when(links.pendingPurge(100)).thenReturn(List.of("a1", "b2"));
        service.reconcilePurges();
        verify(cache).putGone("a1");
        verify(links).markPurged("b2");
        doThrow(new IllegalStateException("redis down")).when(cache).putGone("a1");
        service.reconcilePurges();
    }

    private static LinkRow row(Instant deletedAt, boolean purged) {
        return new LinkRow("abc1234", CLIENT, URL, Instant.now(), deletedAt, 3L, purged);
    }
}
