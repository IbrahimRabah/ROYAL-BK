package com.velora.api.marketing.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** One slide of the home page slider, in the language asked for. */
public record PublicHeroSlideResponse(
        Long id,
        @Schema(description = "What the picture shows, for its alt text") String alt,
        String imageUrl,
        @Schema(description = "The picture for phones; the wide one when none was uploaded") String imageMobileUrl,
        @Schema(description = "A path on this site or an https link; absent when the slide is not a link")
        String linkUrl
) {
}
