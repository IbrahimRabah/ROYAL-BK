package com.velora.api.catalog.feed.service;

import java.time.Duration;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * Keeps the last feed for a few minutes. The address is public and the file reads the whole catalog, so repeated
 * calls must not each cost that much; Meta itself reads it once an hour at most.
 */
@Component
public class MetaProductFeedCache {

    private static final Duration TTL = Duration.ofMinutes(10);

    private final MetaProductFeedService service;
    private String xml;
    private Instant builtAt;

    public MetaProductFeedCache(MetaProductFeedService service) {
        this.service = service;
    }

    public synchronized String get() {
        if (xml == null || builtAt.plus(TTL).isBefore(Instant.now())) {
            xml = service.build();
            builtAt = Instant.now();
        }
        return xml;
    }
}
