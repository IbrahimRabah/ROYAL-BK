package com.velora.api.catalog.label.web;

import com.velora.api.catalog.label.dto.ProductLabelResponse;
import com.velora.api.catalog.label.service.ProductLabelService;
import com.velora.api.catalog.web.LocaleResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Product labels (public)", description = "The labels staff made for groups of products. Public.")
@RestController
@RequestMapping("/api/v1/product-labels")
public class ProductLabelController {

    private final ProductLabelService service;

    public ProductLabelController(ProductLabelService service) {
        this.service = service;
    }

    @Operation(summary = "The active labels, in display order",
            description = "The products of one are at GET /products?labelId=.")
    @GetMapping
    public List<ProductLabelResponse> active(HttpServletRequest request) {
        return service.active(LocaleResolver.resolve(request));
    }
}
