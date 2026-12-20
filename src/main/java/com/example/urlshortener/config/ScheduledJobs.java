package com.example.urlshortener.config;

import com.example.urlshortener.domain.ClickService;
import com.example.urlshortener.domain.GuestService;
import com.example.urlshortener.domain.LinkService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Thin scheduled entry points; every job is idempotent, so all instances may run them. */
@Component
public class ScheduledJobs {

    private final ClickService clicks;
    private final LinkService links;
    private final GuestService guests;

    public ScheduledJobs(ClickService clicks, LinkService links, GuestService guests) {
        this.clicks = clicks;
        this.links = links;
        this.guests = guests;
    }

    @Scheduled(fixedDelayString = "${app.clicks.flush-interval:PT1S}")
    public void flushClicks() {
        clicks.flush();
    }

    @Scheduled(fixedDelayString = "PT5S")
    public void reconcilePurges() {
        links.reconcilePurges();
    }

    /** Ends guests whose 2-hour key has run out: links soft-deleted, key revoked, client disabled. */
    @Scheduled(fixedDelayString = "${app.guest.expiry-interval:PT5M}")
    public void expireGuests() {
        guests.expireEnded();
    }
}
