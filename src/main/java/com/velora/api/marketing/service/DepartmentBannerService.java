package com.velora.api.marketing.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.common.storage.StorageService;
import com.velora.api.common.storage.StorageTransactionSupport;
import com.velora.api.common.storage.StoredFile;
import com.velora.api.marketing.domain.Department;
import com.velora.api.marketing.domain.DepartmentBanner;
import com.velora.api.marketing.dto.AdminDepartmentBannerResponse;
import com.velora.api.marketing.dto.DepartmentBannerSaveRequest;
import com.velora.api.marketing.dto.PublicDepartmentBannerResponse;
import com.velora.api.marketing.repository.DepartmentBannerRepository;
import java.util.Arrays;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * The furniture and architectural banners. The storefront ships with a picture and words for each; staff replace
 * any part of them here, and clearing a part brings the built-in one back.
 */
@Service
public class DepartmentBannerService {

    public enum ImageKind { DESKTOP, MOBILE }

    private static final String ENTITY = "DEPARTMENT_BANNER";
    private static final String FOLDER = "department-banners";

    private final DepartmentBannerRepository repository;
    private final StorageService storageService;
    private final StorageTransactionSupport storageSupport;
    private final AuditService auditService;

    public DepartmentBannerService(DepartmentBannerRepository repository, StorageService storageService,
                                   StorageTransactionSupport storageSupport, AuditService auditService) {
        this.repository = repository;
        this.storageService = storageService;
        this.storageSupport = storageSupport;
        this.auditService = auditService;
    }

    @Transactional(readOnly = true)
    public List<PublicDepartmentBannerResponse> published(String locale) {
        boolean en = "en".equalsIgnoreCase(locale);
        return Arrays.stream(Department.values()).map(this::load)
                .map(b -> new PublicDepartmentBannerResponse(b.getDepartment(),
                        en ? b.getTitleEn() : b.getTitleAr(),
                        en ? b.getSubtitleEn() : b.getSubtitleAr(),
                        en ? b.getButtonEn() : b.getButtonAr(),
                        urlOf(b.getImageKey()), urlOf(b.getImageMobileKey())))
                .toList();
    }

    @Transactional(readOnly = true)
    public List<AdminDepartmentBannerResponse> list() {
        return Arrays.stream(Department.values()).map(this::load).map(this::toAdmin).toList();
    }

    @Transactional
    public AdminDepartmentBannerResponse update(Department department, DepartmentBannerSaveRequest r, Long actorId) {
        DepartmentBanner b = load(department);
        String before = b.getTitleAr();
        b.setTitleAr(blankToNull(r.titleAr()));
        b.setTitleEn(blankToNull(r.titleEn()));
        b.setSubtitleAr(blankToNull(r.subtitleAr()));
        b.setSubtitleEn(blankToNull(r.subtitleEn()));
        b.setButtonAr(blankToNull(r.buttonAr()));
        b.setButtonEn(blankToNull(r.buttonEn()));
        b = repository.save(b);
        audit(b, "UPDATED", before, b.getTitleAr(), actorId);
        return toAdmin(b);
    }

    /** JPEG, PNG, WebP or AVIF, checked by the storage service; replaces the picture there. */
    @Transactional
    public AdminDepartmentBannerResponse setImage(Department department, ImageKind kind, MultipartFile file, Long actorId) {
        DepartmentBanner b = load(department);
        StoredFile stored = storageService.store(file, FOLDER);
        storageSupport.deleteUnlessCommitted(stored.key());
        return replaceImage(b, kind, stored.key(), "IMAGE_" + kind, actorId);
    }

    /** Back to the built-in picture. */
    @Transactional
    public AdminDepartmentBannerResponse removeImage(Department department, ImageKind kind, Long actorId) {
        return replaceImage(load(department), kind, null, "IMAGE_REMOVED_" + kind, actorId);
    }

    private AdminDepartmentBannerResponse replaceImage(DepartmentBanner b, ImageKind kind, String key, String what,
                                                       Long actorId) {
        String old = kind == ImageKind.MOBILE ? b.getImageMobileKey() : b.getImageKey();
        if (kind == ImageKind.MOBILE) {
            b.setImageMobileKey(key);
        } else {
            b.setImageKey(key);
        }
        b = repository.save(b);
        storageSupport.deleteAfterCommit(old);
        audit(b, what, old, key, actorId);
        return toAdmin(b);
    }

    /** V34 adds both rows; a missing one is simply a banner nobody changed yet. */
    private DepartmentBanner load(Department department) {
        return repository.findById(department).orElseGet(() -> {
            DepartmentBanner b = new DepartmentBanner();
            b.setDepartment(department);
            return b;
        });
    }

    private AdminDepartmentBannerResponse toAdmin(DepartmentBanner b) {
        return new AdminDepartmentBannerResponse(b.getDepartment(), b.getTitleAr(), b.getTitleEn(), b.getSubtitleAr(),
                b.getSubtitleEn(), b.getButtonAr(), b.getButtonEn(), urlOf(b.getImageKey()),
                urlOf(b.getImageMobileKey()), b.getUpdatedAt());
    }

    private String urlOf(String key) {
        return key == null ? null : storageService.urlFor(key);
    }

    private void audit(DepartmentBanner b, String what, String from, String to, Long actorId) {
        auditService.record(AuditAction.DEPARTMENT_BANNER_CHANGED, ENTITY, b.getDepartment(),
                b.getDepartment().name(), from, to, what, actorId);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
