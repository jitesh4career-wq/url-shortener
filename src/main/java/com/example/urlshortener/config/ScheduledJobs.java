package com.example.urlshortener.config;

import com.example.urlshortener.domain.ClickService;
import com.example.urlshortener.domain.LinkService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Thin scheduled entry points; every job is idempotent, so all instances may run them. */
@Component
public class ScheduledJobs {

    private final ClickService clicks;
    private final LinkService links;

    public ScheduledJobs(ClickService clicks, LinkService links) {
        this.clicks = clicks;
        this.links = links;
    }

    @Scheduled(fixedDelayString = "${app.clicks.flush-interval:PT1S}")
    public void flushClicks() {
        clicks.flush();
    }

    @Scheduled(fixedDelayString = "PT5S")
    public void reconcilePurges() {
        links.reconcilePurges();
    }
}
