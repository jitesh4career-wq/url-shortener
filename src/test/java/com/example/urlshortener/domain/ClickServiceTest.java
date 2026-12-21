package com.example.urlshortener.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.urlshortener.persistence.ClickBuffer;
import com.example.urlshortener.persistence.LinkRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;

class ClickServiceTest {

    private final ClickBuffer buffer = mock(ClickBuffer.class);
    private final LinkRepository links = mock(LinkRepository.class);
    private final ClickService clicks = new ClickService(buffer, links);

    @Test
    void aWorkingBufferCountsInRedisOnly() {
        clicks.record("abc1234");
        verify(buffer).increment(eq("abc1234"), anyString());
        verify(links, never()).addClicks(anyString(), anyLong());
        assertThat(clicks.uncertainClicks()).isZero();
    }

    @Test
    void aTimedOutIncrementIsCountedInPostgresAndTakenBackIfRedisRanItLate() {
        doThrow(new QueryTimeoutException("slow")).when(buffer).increment(anyString(), anyString());
        clicks.record("abc1234");
        verify(links).addClicks("abc1234", 1L);
        assertThat(clicks.uncertainClicks()).isEqualTo(1);

        when(buffer.wasCounted(anyString())).thenReturn(true);
        clicks.flush();
        verify(links).addClicks("abc1234", -1L);
        assertThat(clicks.uncertainClicks()).isZero();
    }

    @Test
    void aClickRedisNeverRanStaysCountedOnce() {
        doThrow(new QueryTimeoutException("slow")).when(buffer).increment(anyString(), anyString());
        clicks.record("abc1234");
        when(buffer.wasCounted(anyString())).thenReturn(false);
        clicks.flush();
        verify(links, never()).addClicks("abc1234", -1L);
        assertThat(clicks.uncertainClicks()).isZero();
    }

    @Test
    void reconciliationWaitsWhileRedisIsStillDown() {
        doThrow(new QueryTimeoutException("slow")).when(buffer).increment(anyString(), anyString());
        clicks.record("abc1234");
        when(buffer.wasCounted(anyString())).thenThrow(new QueryTimeoutException("still slow"));
        clicks.flush();
        assertThat(clicks.uncertainClicks()).isEqualTo(1);
        verify(links, never()).addClicks("abc1234", -1L);
    }

    @Test
    void aClickThatCannotBeCountedAnywhereGives503() {
        doThrow(new QueryTimeoutException("slow")).when(buffer).increment(anyString(), anyString());
        doThrow(new QueryTimeoutException("db down")).when(links).addClicks("abc1234", 1L);
        assertThatThrownBy(() -> clicks.record("abc1234"))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.status()).isEqualTo(503));
        assertThat(clicks.uncertainClicks()).isZero();
    }
}
