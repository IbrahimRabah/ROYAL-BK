package com.velora.api.marketing.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.storage.StorageService;
import com.velora.api.common.storage.StorageTransactionSupport;
import com.velora.api.common.storage.StoredFile;
import com.velora.api.marketing.domain.HeroSlide;
import com.velora.api.marketing.dto.AdminHeroSlideResponse;
import com.velora.api.marketing.dto.HeroSlideSaveRequest;
import com.velora.api.marketing.dto.PublicHeroSlideResponse;
import com.velora.api.marketing.repository.HeroSlideRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * The slider at the top of the home page. Staff add slides, upload a wide picture (and optionally one for phones),
 * put them in order and switch them on and off; the storefront shows the ones that are on, inside their dates and
 * have a picture. The link is checked like the announcement's: a path on this site or an https address.
 */
@Service
public class HeroSlideService {

    public enum ImageKind { DESKTOP, MOBILE }

    private static final String ENTITY = "HERO_SLIDE";
    private static final Pattern SAFE_LINK = Pattern.compile("^(/(?!/)\\S*|https://\\S+)$");

    private final HeroSlideRepository repository;
    private final StorageService storageService;
    private final StorageTransactionSupport storageSupport;
    private final AuditService auditService;

    public HeroSlideService(HeroSlideRepository repository, StorageService storageService,
                            StorageTransactionSupport storageSupport, AuditService auditService) {
        this.repository = repository;
        this.storageService = storageService;
        this.storageSupport = storageSupport;
        this.auditService = auditService;
    }

    // --------------------------------------------------------------------- public

    @Transactional(readOnly = true)
    public List<PublicHeroSlideResponse> active(String locale) {
        OffsetDateTime now = now();
        boolean en = "en".equalsIgnoreCase(locale);
        return repository.findByActiveTrueOrderByPositionAscIdAsc().stream()
                .filter(s -> s.showingAt(now))
                .map(s -> {
                    String wide = storageService.urlFor(s.getImageKey());
                    String phone = s.getImageMobileKey() == null ? wide : storageService.urlFor(s.getImageMobileKey());
                    String alt = en && notBlank(s.getTitleEn()) ? s.getTitleEn() : s.getTitleAr();
                    return new PublicHeroSlideResponse(s.getId(), alt, wide, phone, s.getLinkUrl());
                })
                .toList();
    }

    // ---------------------------------------------------------------------- admin

    @Transactional(readOnly = true)
    public List<AdminHeroSlideResponse> list() {
        OffsetDateTime now = now();
        return repository.findAllByOrderByPositionAscIdAsc().stream().map(s -> toAdmin(s, now)).toList();
    }

    @Transactional
    public AdminHeroSlideResponse create(HeroSlideSaveRequest request, Long actorId) {
        HeroSlide s = new HeroSlide();
        apply(s, request);
        s.setCreatedBy(actorId);
        s.setPosition(repository.findAllByOrderByPositionAscIdAsc().stream().mapToInt(HeroSlide::getPosition)
                .max().orElse(-1) + 1);
        repository.save(s);
        audit(s, "CREATED", null, s.getTitleAr(), actorId);
        return toAdmin(s, now());
    }

    @Transactional
    public AdminHeroSlideResponse update(Long id, HeroSlideSaveRequest request, Long actorId) {
        HeroSlide s = load(id);
        String before = s.getTitleAr();
        apply(s, request);
        repository.save(s);
        audit(s, "UPDATED", before, s.getTitleAr(), actorId);
        return toAdmin(s, now());
    }

    @Transactional
    public AdminHeroSlideResponse setActive(Long id, boolean active, Long actorId) {
        HeroSlide s = load(id);
        s.setActive(active);
        repository.save(s);
        audit(s, active ? "SWITCHED_ON" : "SWITCHED_OFF", String.valueOf(!active), String.valueOf(active), actorId);
        return toAdmin(s, now());
    }

    @Transactional
    public void delete(Long id, Long actorId) {
        HeroSlide s = load(id);
        audit(s, "DELETED", s.getTitleAr(), null, actorId);
        storageSupport.deleteAfterCommit(s.getImageKey());
        storageSupport.deleteAfterCommit(s.getImageMobileKey());
        repository.delete(s);
    }

    /** The ids in the order they should play: each takes its index as its position. */
    @Transactional
    public int reorder(List<Long> ids, Long actorId) {
        int position = 0;
        for (Long id : ids) {
            HeroSlide s = load(id);
            s.setPosition(position++);
            repository.save(s);
        }
        auditService.record(AuditAction.HERO_SLIDE_CHANGED, ENTITY, ids.get(0), "reorder", null, null,
                "REORDERED " + ids.size(), actorId);
        return ids.size();
    }

    /** JPEG, PNG, WebP or AVIF, checked by the storage service; replaces the picture there. */
    @Transactional
    public AdminHeroSlideResponse setImage(Long id, ImageKind kind, MultipartFile file, Long actorId) {
        HeroSlide s = load(id);
        StoredFile stored = storageService.store(file, "hero");
        storageSupport.deleteUnlessCommitted(stored.key());
        String old = kind == ImageKind.MOBILE ? s.getImageMobileKey() : s.getImageKey();
        if (kind == ImageKind.MOBILE) {
            s.setImageMobileKey(stored.key());
        } else {
            s.setImageKey(stored.key());
        }
        repository.save(s);
        storageSupport.deleteAfterCommit(old);
        audit(s, "IMAGE_" + kind, old, stored.key(), actorId);
        return toAdmin(s, now());
    }

    @Transactional
    public AdminHeroSlideResponse removeImage(Long id, ImageKind kind, Long actorId) {
        HeroSlide s = load(id);
        String old = kind == ImageKind.MOBILE ? s.getImageMobileKey() : s.getImageKey();
        if (kind == ImageKind.MOBILE) {
            s.setImageMobileKey(null);
        } else {
            s.setImageKey(null);
        }
        repository.save(s);
        storageSupport.deleteAfterCommit(old);
        audit(s, "IMAGE_REMOVED_" + kind, old, null, actorId);
        return toAdmin(s, now());
    }

    // ------------------------------------------------------------------- internals

    private void apply(HeroSlide s, HeroSlideSaveRequest r) {
        if (!notBlank(r.titleAr())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "The Arabic description of the picture is required");
        }
        if (notBlank(r.linkUrl()) && !SAFE_LINK.matcher(r.linkUrl().strip()).matches()) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED,
                    "The link must be a path on this site (starting with /) or an https address");
        }
        if (r.startsAt() != null && r.endsAt() != null && !r.endsAt().isAfter(r.startsAt())) {
            throw new BusinessException(ErrorCode.VALIDATION_FAILED, "The slide must end after it starts");
        }
        s.setTitleAr(r.titleAr().strip());
        s.setTitleEn(blankToNull(r.titleEn()));
        s.setLinkUrl(blankToNull(r.linkUrl()));
        s.setStartsAt(r.startsAt());
        s.setEndsAt(r.endsAt());
        s.setActive(r.active() == null || r.active());
    }

    private AdminHeroSlideResponse toAdmin(HeroSlide s, OffsetDateTime now) {
        return new AdminHeroSlideResponse(s.getId(), s.getTitleAr(), s.getTitleEn(), s.getLinkUrl(),
                urlOf(s.getImageKey()), urlOf(s.getImageMobileKey()), s.getStartsAt(), s.getEndsAt(), s.isActive(),
                s.getPosition(), s.showingAt(now), s.getUpdatedAt());
    }

    private String urlOf(String key) {
        return key == null ? null : storageService.urlFor(key);
    }

    private HeroSlide load(Long id) {
        return repository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.HERO_SLIDE_NOT_FOUND));
    }

    private void audit(HeroSlide s, String what, String from, String to, Long actorId) {
        auditService.record(AuditAction.HERO_SLIDE_CHANGED, ENTITY, s.getId(), s.getTitleAr(), from, to, what, actorId);
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String blankToNull(String s) {
        return notBlank(s) ? s.strip() : null;
    }
}
