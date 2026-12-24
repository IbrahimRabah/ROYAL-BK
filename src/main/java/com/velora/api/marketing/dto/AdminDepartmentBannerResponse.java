package com.velora.api.marketing.dto;

import com.velora.api.marketing.domain.Department;
import java.time.OffsetDateTime;

/** A department banner as the admin sees it; a null field shows the built-in picture or words. */
public record AdminDepartmentBannerResponse(
        Department department,
        String titleAr,
        String titleEn,
        String subtitleAr,
        String subtitleEn,
        String buttonAr,
        String buttonEn,
        String imageUrl,
        String imageMobileUrl,
        OffsetDateTime updatedAt
) {
}
