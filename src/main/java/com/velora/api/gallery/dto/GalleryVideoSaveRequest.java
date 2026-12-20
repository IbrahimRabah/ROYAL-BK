package com.velora.api.gallery.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** A video's words and switch. The video file and its cover picture are uploaded separately. */
public record GalleryVideoSaveRequest(
        @NotBlank @Size(max = 150) String titleAr,
        @Size(max = 150) String titleEn,
        @Size(max = 500) String descriptionAr,
        @Size(max = 500) String descriptionEn,
        Boolean active
) {
}
