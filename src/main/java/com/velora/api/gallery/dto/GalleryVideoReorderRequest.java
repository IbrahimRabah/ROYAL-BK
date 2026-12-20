package com.velora.api.gallery.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;

public record GalleryVideoReorderRequest(@NotEmpty @Size(max = 200) List<Long> ids) {
}
