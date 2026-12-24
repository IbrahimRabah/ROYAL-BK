package com.velora.api.marketing.dto;

import jakarta.validation.constraints.Size;

/** A banner's words. A blank one goes back to the storefront's built-in words. */
public record DepartmentBannerSaveRequest(
        @Size(max = 100) String titleAr,
        @Size(max = 100) String titleEn,
        @Size(max = 200) String subtitleAr,
        @Size(max = 200) String subtitleEn,
        @Size(max = 40) String buttonAr,
        @Size(max = 40) String buttonEn
) {
}
