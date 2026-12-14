package com.velora.api.marketing.domain;

import com.velora.api.common.audit.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * One picture of the slider at the top of the home page. Shown while it is switched on, inside its dates and has a
 * wide image; the phone image is optional (the wide one is used when it is missing).
 */
@Entity
@Table(name = "hero_slide")
@Getter
@Setter
@NoArgsConstructor
public class HeroSlide extends BaseAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** What the picture shows, for screen readers and as its name in the admin. */
    @Column(name = "title_ar", nullable = false, length = 150)
    private String titleAr;

    @Column(name = "title_en", length = 150)
    private String titleEn;

    /** A path on this site («/categories/beds») or an https link; null when the slide is not a link. */
    @Column(name = "link_url", length = 500)
    private String linkUrl;

    @Column(name = "image_key", length = 500)
    private String imageKey;

    @Column(name = "image_mobile_key", length = 500)
    private String imageMobileKey;

    @Column(name = "starts_at")
    private OffsetDateTime startsAt;

    @Column(name = "ends_at")
    private OffsetDateTime endsAt;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "created_by")
    private Long createdBy;

    /** Whether visitors see it at {@code now}. */
    public boolean showingAt(OffsetDateTime now) {
        return active && imageKey != null
                && (startsAt == null || !now.isBefore(startsAt))
                && (endsAt == null || now.isBefore(endsAt));
    }
}
