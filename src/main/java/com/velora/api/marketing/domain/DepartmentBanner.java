package com.velora.api.marketing.domain;

import com.velora.api.common.audit.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * What staff changed on a department's banner. The two rows always exist; a null column means the storefront shows
 * its built-in picture or words there.
 */
@Entity
@Table(name = "department_banner")
@Getter
@Setter
@NoArgsConstructor
public class DepartmentBanner extends BaseAuditEntity {

    @Id
    @Enumerated(EnumType.STRING)
    @Column(name = "department", length = 20)
    private Department department;

    @Column(name = "title_ar", length = 100)
    private String titleAr;

    @Column(name = "title_en", length = 100)
    private String titleEn;

    @Column(name = "subtitle_ar", length = 200)
    private String subtitleAr;

    @Column(name = "subtitle_en", length = 200)
    private String subtitleEn;

    @Column(name = "button_ar", length = 40)
    private String buttonAr;

    @Column(name = "button_en", length = 40)
    private String buttonEn;

    @Column(name = "image_key", length = 500)
    private String imageKey;

    @Column(name = "image_mobile_key", length = 500)
    private String imageMobileKey;
}
