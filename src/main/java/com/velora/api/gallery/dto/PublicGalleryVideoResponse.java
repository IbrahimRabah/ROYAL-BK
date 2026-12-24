package com.velora.api.gallery.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/** One video or photo of the showroom page, in the language asked for. Exactly one of the two URLs is there. */
public record PublicGalleryVideoResponse(
        Long id,
        @Schema(description = "Absent when none was written") String title,
        @Schema(description = "Absent when none was written") String description,
        String videoUrl,
        String imageUrl,
        @Schema(description = "The cover picture shown before it plays; absent when none was uploaded") String posterUrl,
        @Schema(description = "The category it leads to; absent when none was picked or it is switched off")
        GalleryCategoryResponse category
) {
}
