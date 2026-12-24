package com.velora.api.gallery.dto;

import jakarta.validation.constraints.Size;

/** An entry's words (all optional), the category it leads to and its switch. Its files are uploaded separately. */
public record GalleryVideoSaveRequest(
        @Size(max = 150) String titleAr,
        @Size(max = 150) String titleEn,
        @Size(max = 500) String descriptionAr,
        @Size(max = 500) String descriptionEn,
        Long categoryId,
        Boolean active
) {
}
