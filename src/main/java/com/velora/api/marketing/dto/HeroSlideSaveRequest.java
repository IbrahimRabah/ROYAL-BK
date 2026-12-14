package com.velora.api.marketing.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.OffsetDateTime;

/** A slide's words, link and schedule. The images are uploaded separately, once the slide exists. */
public record HeroSlideSaveRequest(
        @NotBlank @Size(max = 150) String titleAr,
        @Size(max = 150) String titleEn,
        @Size(max = 500) String linkUrl,
        OffsetDateTime startsAt,
        OffsetDateTime endsAt,
        Boolean active
) {
}
