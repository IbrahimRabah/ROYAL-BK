package com.velora.api.catalog.label.service;

import com.velora.api.audit.domain.AuditAction;
import com.velora.api.audit.service.AuditService;
import com.velora.api.catalog.domain.Product;
import com.velora.api.catalog.domain.ProductImage;
import com.velora.api.catalog.label.domain.ProductLabel;
import com.velora.api.catalog.label.dto.AdminProductLabelResponse;
import com.velora.api.catalog.label.dto.LabelledProductResponse;
import com.velora.api.catalog.label.dto.ProductLabelResponse;
import com.velora.api.catalog.label.dto.ProductLabelSaveRequest;
import com.velora.api.catalog.label.repository.ProductLabelRepository;
import com.velora.api.catalog.repository.ProductRepository;
import com.velora.api.catalog.spec.ProductSpecifications;
import com.velora.api.common.dto.PageResponse;
import com.velora.api.common.exception.BusinessException;
import com.velora.api.common.exception.ErrorCode;
import com.velora.api.common.storage.StorageService;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The labels staff make for groups of products, and which products are under each. */
@Service
public class ProductLabelService {

    private static final String ENTITY = "PRODUCT_LABEL";
    private static final int MAX_PAGE_SIZE = 100;

    private final ProductLabelRepository repository;
    private final ProductRepository productRepository;
    private final StorageService storageService;
    private final AuditService auditService;

    public ProductLabelService(ProductLabelRepository repository, ProductRepository productRepository,
                               StorageService storageService, AuditService auditService) {
        this.repository = repository;
        this.productRepository = productRepository;
        this.storageService = storageService;
        this.auditService = auditService;
    }

    // --------------------------------------------------------------------- public

    @Transactional(readOnly = true)
    public List<ProductLabelResponse> active(String locale) {
        return repository.findByActiveTrueOrderByPositionAscIdAsc().stream()
                .map(l -> new ProductLabelResponse(l.getId(), l.nameFor(locale), l.getTheme().name(), l.isShowOnHome()))
                .toList();
    }

    // ---------------------------------------------------------------------- admin

    @Transactional(readOnly = true)
    public List<AdminProductLabelResponse> list() {
        Map<Long, Long> counts = counts();
        return repository.findAllByOrderByPositionAscIdAsc().stream().map(l -> toAdmin(l, counts)).toList();
    }

    @Transactional
    public AdminProductLabelResponse create(ProductLabelSaveRequest request, Long actorId) {
        ProductLabel label = new ProductLabel();
        apply(label, request);
        label.setPosition(repository.findAllByOrderByPositionAscIdAsc().stream()
                .mapToInt(ProductLabel::getPosition).max().orElse(-1) + 1);
        repository.save(label);
        audit(label, "CREATED", null, label.getNameAr(), actorId);
        return toAdmin(label, Map.of());
    }

    @Transactional
    public AdminProductLabelResponse update(Long id, ProductLabelSaveRequest request, Long actorId) {
        ProductLabel label = load(id);
        String before = label.getNameAr();
        apply(label, request);
        repository.save(label);
        audit(label, "UPDATED", before, label.getNameAr(), actorId);
        return toAdmin(label, counts());
    }

    @Transactional
    public AdminProductLabelResponse setActive(Long id, boolean active, Long actorId) {
        ProductLabel label = load(id);
        label.setActive(active);
        repository.save(label);
        audit(label, active ? "SWITCHED_ON" : "SWITCHED_OFF", String.valueOf(!active), String.valueOf(active), actorId);
        return toAdmin(label, counts());
    }

    /** The products only lose the label: the database removes the links with it. */
    @Transactional
    public void delete(Long id, Long actorId) {
        ProductLabel label = load(id);
        audit(label, "DELETED", label.getNameAr(), null, actorId);
        repository.delete(label);
    }

    @Transactional
    public int reorder(List<Long> ids, Long actorId) {
        int position = 0;
        for (Long id : ids) {
            ProductLabel label = load(id);
            label.setPosition(position++);
            repository.save(label);
        }
        auditService.record(AuditAction.PRODUCT_LABEL_CHANGED, ENTITY, ids.get(0), "reorder", null, null,
                "REORDERED " + ids.size(), actorId);
        return ids.size();
    }

    // ------------------------------------------------------------------- products

    @Transactional(readOnly = true)
    public PageResponse<LabelledProductResponse> products(Long id, int page, int size) {
        load(id);
        PageRequest pageable = PageRequest.of(Math.max(0, page), Math.max(1, Math.min(size, MAX_PAGE_SIZE)),
                Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
        return PageResponse.from(productRepository.findAll(ProductSpecifications.carriesLabel(id), pageable), p -> {
            ProductImage image = p.mainImage();
            return new LabelledProductResponse(p.getId(), p.getSlug(), p.nameFor("ar"), p.getStatus().name(),
                    image == null ? null : storageService.urlFor(image.getUrl()));
        });
    }

    /** Puts products under the label; one that already has it stays as it is. */
    @Transactional
    public AdminProductLabelResponse addProducts(Long id, List<Long> productIds, Long actorId) {
        ProductLabel label = load(id);
        Set<Long> wanted = new HashSet<>(productIds);
        List<Product> products = productRepository.findAllById(wanted);
        if (products.size() != wanted.size()) {
            throw new BusinessException(ErrorCode.PRODUCT_NOT_FOUND);
        }
        products.forEach(p -> p.getLabels().add(label));
        productRepository.saveAllAndFlush(products);
        audit(label, "PRODUCTS_ADDED", null, abbreviate(wanted.toString()), actorId);
        return toAdmin(label, counts());
    }

    @Transactional
    public AdminProductLabelResponse removeProduct(Long id, Long productId, Long actorId) {
        ProductLabel label = load(id);
        Product product = productRepository.findById(productId)
                .orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_NOT_FOUND));
        product.getLabels().removeIf(l -> l.getId().equals(id));
        productRepository.saveAndFlush(product);
        audit(label, "PRODUCT_REMOVED", String.valueOf(productId), null, actorId);
        return toAdmin(label, counts());
    }

    // ------------------------------------------------------------------- internals

    private static void apply(ProductLabel label, ProductLabelSaveRequest r) {
        label.setNameAr(r.nameAr().strip());
        label.setNameEn(r.nameEn() == null || r.nameEn().isBlank() ? null : r.nameEn().strip());
        label.setTheme(r.theme());
        label.setActive(r.active() == null || r.active());
        label.setShowOnHome(r.showOnHome() == null || r.showOnHome());
        label.setShowAsBadge(r.showAsBadge() == null || r.showAsBadge());
    }

    private Map<Long, Long> counts() {
        return repository.countProducts().stream()
                .collect(Collectors.toMap(row -> (Long) row[0], row -> (Long) row[1]));
    }

    private static AdminProductLabelResponse toAdmin(ProductLabel l, Map<Long, Long> counts) {
        return new AdminProductLabelResponse(l.getId(), l.getNameAr(), l.getNameEn(), l.getTheme().name(),
                l.isActive(), l.isShowOnHome(), l.isShowAsBadge(), l.getPosition(),
                counts.getOrDefault(l.getId(), 0L));
    }

    private ProductLabel load(Long id) {
        return repository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.PRODUCT_LABEL_NOT_FOUND));
    }

    private void audit(ProductLabel l, String what, String from, String to, Long actorId) {
        auditService.record(AuditAction.PRODUCT_LABEL_CHANGED, ENTITY, l.getId(), l.getNameAr(), from, to, what, actorId);
    }

    private static String abbreviate(String s) {
        return s.length() > 200 ? s.substring(0, 200) : s;
    }
}
