package com.velora.api.gallery.domain;

import com.velora.api.common.audit.BaseAuditEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** One video of the «معرضنا» (showroom) page. */
@Entity
@Table(name = "gallery_video")
@Getter
@Setter
@NoArgsConstructor
public class GalleryVideo extends BaseAuditEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "title_ar", nullable = false, length = 150)
    private String titleAr;

    @Column(name = "title_en", length = 150)
    private String titleEn;

    @Column(name = "description_ar", length = 500)
    private String descriptionAr;

    @Column(name = "description_en", length = 500)
    private String descriptionEn;

    /** Storage key of the video (MP4, MOV or WebM); the video is not shown until one is uploaded. */
    @Column(name = "video_key", length = 500)
    private String videoKey;

    /** Storage key of the cover picture shown before the video plays; optional. */
    @Column(name = "poster_key", length = 500)
    private String posterKey;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "position", nullable = false)
    private int position;

    @Column(name = "created_by")
    private Long createdBy;

    /** Whether visitors see it: switched on and with a video file. */
    public boolean isShowing() {
        return active && videoKey != null;
    }
}
