package com.velora.api.marketing.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.OffsetDateTime;

/** One slide as the admin sees it. */
public record AdminHeroSlideResponse(
        Long id,
        String titleAr,
        String titleEn,
        String linkUrl,
        String imageUrl,
        String imageMobileUrl,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        boolean active,
        int position,
        @Schema(description = "Whether visitors see it right now: on, inside its dates, and with a wide image")
        boolean showingNow,
        OffsetDateTime updatedAt
) {
}
