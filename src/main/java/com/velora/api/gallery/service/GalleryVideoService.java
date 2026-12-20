package com.velora.api.gallery.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.storage.MediaKind;
import com.velora.api.common.storage.StorageService;
import com.velora.api.common.storage.StorageTransactionSupport;
import com.velora.api.common.storage.StoredFile;
import com.velora.api.gallery.domain.GalleryVideo;
import com.velora.api.gallery.dto.AdminGalleryVideoResponse;
import com.velora.api.gallery.dto.GalleryVideoSaveRequest;
import com.velora.api.gallery.dto.PublicGalleryVideoResponse;
import com.velora.api.gallery.repository.GalleryVideoRepository;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * The videos of the «معرضنا» page. Made like the home page slides: create the entry with its words, then
 * upload the video (MP4, MOV or WebM up to 200 MB) and, if wanted, a cover picture. A video shows when it is
 * switched on and has its file, in position order. Files replaced or deleted go after the change commits.
 */
@Service
public class GalleryVideoService {

    public enum FileKind { VIDEO, POSTER }

    private static final String ENTITY = "GALLERY_VIDEO";
    static final String VIDEO_FOLDER = "gallery-videos";
    static final String POSTER_FOLDER = "gallery-posters";

    private final GalleryVideoRepository repository;
    private final StorageService storageService;
    private final StorageTransactionSupport storageSupport;
    private final AuditService auditService;

    public GalleryVideoService(GalleryVideoRepository repository, StorageService storageService,
                               StorageTransactionSupport storageSupport, AuditService auditService) {
        this.repository = repository;
        this.storageService = storageService;
        this.storageSupport = storageSupport;
        this.auditService = auditService;
    }

    // --------------------------------------------------------------------- public

    @Transactional(readOnly = true)
    public List<PublicGalleryVideoResponse> showing(String locale) {
        boolean en = "en".equalsIgnoreCase(locale);
        return repository.findByActiveTrueAndVideoKeyNotNullOrderByPositionAscIdAsc().stream()
                .map(v -> new PublicGalleryVideoResponse(
                        v.getId(),
                        en && notBlank(v.getTitleEn()) ? v.getTitleEn() : v.getTitleAr(),
                        en && notBlank(v.getDescriptionEn()) ? v.getDescriptionEn() : v.getDescriptionAr(),
                        storageService.urlFor(v.getVideoKey()),
                        urlOf(v.getPosterKey())))
                .toList();
    }

    // ---------------------------------------------------------------------- admin

    @Transactional(readOnly = true)
    public List<AdminGalleryVideoResponse> list() {
        return repository.findAllByOrderByPositionAscIdAsc().stream().map(this::toAdmin).toList();
    }

    @Transactional
    public AdminGalleryVideoResponse create(GalleryVideoSaveRequest request, Long actorId) {
        GalleryVideo v = new GalleryVideo();
        apply(v, request);
        v.setCreatedBy(actorId);
        v.setPosition(repository.findAllByOrderByPositionAscIdAsc().stream().mapToInt(GalleryVideo::getPosition)
                .max().orElse(-1) + 1);
        repository.save(v);
        audit(v, "CREATED", null, v.getTitleAr(), actorId);
        return toAdmin(v);
    }

    @Transactional
    public AdminGalleryVideoResponse update(Long id, GalleryVideoSaveRequest request, Long actorId) {
        GalleryVideo v = load(id);
        String before = v.getTitleAr();
        apply(v, request);
        repository.save(v);
        audit(v, "UPDATED", before, v.getTitleAr(), actorId);
        return toAdmin(v);
    }

    @Transactional
    public AdminGalleryVideoResponse setActive(Long id, boolean active, Long actorId) {
        GalleryVideo v = load(id);
        v.setActive(active);
        repository.save(v);
        audit(v, active ? "SWITCHED_ON" : "SWITCHED_OFF", String.valueOf(!active), String.valueOf(active), actorId);
        return toAdmin(v);
    }

    @Transactional
    public void delete(Long id, Long actorId) {
        GalleryVideo v = load(id);
        audit(v, "DELETED", v.getTitleAr(), null, actorId);
        storageSupport.deleteAfterCommit(v.getVideoKey());
        storageSupport.deleteAfterCommit(v.getPosterKey());
        repository.delete(v);
    }

    /** The ids in the order they should appear: each takes its index as its position. */
    @Transactional
    public int reorder(List<Long> ids, Long actorId) {
        int position = 0;
        for (Long id : ids) {
            GalleryVideo v = load(id);
            v.setPosition(position++);
            repository.save(v);
        }
        auditService.record(AuditAction.GALLERY_VIDEO_CHANGED, ENTITY, ids.get(0), "reorder", null, null,
                "REORDERED " + ids.size(), actorId);
        return ids.size();
    }

    /** VIDEO: MP4, MOV or WebM up to 200 MB. POSTER: a JPEG, PNG, WebP or AVIF picture up to 5 MB. */
    @Transactional
    public AdminGalleryVideoResponse setFile(Long id, FileKind kind, MultipartFile file, Long actorId) {
        GalleryVideo v = load(id);
        StoredFile stored = kind == FileKind.VIDEO
                ? storageService.storeMedia(file, VIDEO_FOLDER, MediaKind.VIDEO)
                : storageService.store(file, POSTER_FOLDER);
        storageSupport.deleteUnlessCommitted(stored.key());
        String old = kind == FileKind.VIDEO ? v.getVideoKey() : v.getPosterKey();
        if (kind == FileKind.VIDEO) {
            v.setVideoKey(stored.key());
        } else {
            v.setPosterKey(stored.key());
        }
        repository.save(v);
        storageSupport.deleteAfterCommit(old);
        audit(v, kind + "_UPLOADED", old, stored.key(), actorId);
        return toAdmin(v);
    }

    /** Only the cover picture can be removed on its own: a video entry without its video is deleted instead. */
    @Transactional
    public AdminGalleryVideoResponse removePoster(Long id, Long actorId) {
        GalleryVideo v = load(id);
        String old = v.getPosterKey();
        v.setPosterKey(null);
        repository.save(v);
        storageSupport.deleteAfterCommit(old);
        audit(v, "POSTER_REMOVED", old, null, actorId);
        return toAdmin(v);
    }

    // ------------------------------------------------------------------- internals

    private void apply(GalleryVideo v, GalleryVideoSaveRequest r) {
        if (!notBlank(r.titleAr())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "The Arabic title is required");
        }
        v.setTitleAr(r.titleAr().strip());
        v.setTitleEn(blankToNull(r.titleEn()));
        v.setDescriptionAr(blankToNull(r.descriptionAr()));
        v.setDescriptionEn(blankToNull(r.descriptionEn()));
        v.setActive(r.active() == null || r.active());
    }

    private AdminGalleryVideoResponse toAdmin(GalleryVideo v) {
        return new AdminGalleryVideoResponse(v.getId(), v.getTitleAr(), v.getTitleEn(), v.getDescriptionAr(),
                v.getDescriptionEn(), urlOf(v.getVideoKey()), urlOf(v.getPosterKey()), v.isActive(), v.getPosition(),
                v.isShowing(), v.getUpdatedAt());
    }

    private String urlOf(String key) {
        return key == null ? null : storageService.urlFor(key);
    }

    private GalleryVideo load(Long id) {
        return repository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.GALLERY_VIDEO_NOT_FOUND));
    }

    private void audit(GalleryVideo v, String what, String from, String to, Long actorId) {
        auditService.record(AuditAction.GALLERY_VIDEO_CHANGED, ENTITY, v.getId(), v.getTitleAr(), from, to, what,
                actorId);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String blankToNull(String s) {
        return notBlank(s) ? s.strip() : null;
    }
}
