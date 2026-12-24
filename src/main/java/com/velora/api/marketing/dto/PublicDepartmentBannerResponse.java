package com.velora.api.marketing.dto;

import com.velora.api.marketing.domain.Department;
import io.swagger.v3.oas.annotations.media.Schema;

/** What staff changed on a department banner, in the language asked for. Absent = keep the built-in one. */
public record PublicDepartmentBannerResponse(
        Department department,
        String title,
        String subtitle,
        String button,
        String imageUrl,
        @Schema(description = "The picture for phones; absent when none was uploaded") String imageMobileUrl
) {
}
