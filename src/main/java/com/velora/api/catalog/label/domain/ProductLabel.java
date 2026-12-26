package com.velora.api.catalog.label.domain;

import com.velora.api.common.audit.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * A label staff made for a group of products («عروض الصيف»). While it is active it can be a strip on the home page,
 * a badge on the product card, or both. Which products carry it is owned by {@code Product.labels}.
 */
@Entity
@Table(name = "product_label")
@Getter
@Setter
@NoArgsConstructor
public class ProductLabel extends BaseAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "name_ar", nullable = false, length = 60)
    private String nameAr;

    @Column(name = "name_en", length = 60)
    private String nameEn;

    @Enumerated(EnumType.STRING)
    @Column(name = "theme", nullable = false, length = 20)
    private LabelTheme theme = LabelTheme.GOLD;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "show_on_home", nullable = false)
    private boolean showOnHome = true;

    @Column(name = "show_as_badge", nullable = false)
    private boolean showAsBadge = true;

    @Column(name = "position", nullable = false)
    private int position;

    /** English falls back to Arabic rather than rendering an empty badge. */
    public String nameFor(String locale) {
        return "en".equalsIgnoreCase(locale) && nameEn != null && !nameEn.isBlank() ? nameEn : nameAr;
    }
}
