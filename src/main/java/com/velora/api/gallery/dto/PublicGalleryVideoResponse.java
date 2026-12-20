package com.velora.api.gallery.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** One video of the showroom page, in the language asked for. */
public record PublicGalleryVideoResponse(
        Long id,
        String title,
        @Schema(description = "Absent when none was written") String description,
        String videoUrl,
        @Schema(description = "The cover picture shown before it plays; absent when none was uploaded") String posterUrl
) {
}
