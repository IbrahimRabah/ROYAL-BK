package com.velora.api.gallery.web;

import com.velora.api.catalog.web.LocaleResolver;
import com.velora.api.gallery.dto.PublicGalleryVideoResponse;
import com.velora.api.gallery.service.GalleryVideoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Showroom (public)", description = "The photos and videos of the «معرضنا» page. Public.")
@RestController
@RequestMapping("/api/v1/gallery")
public class GalleryPublicController {

    private final GalleryVideoService service;

    public GalleryPublicController(GalleryVideoService service) {
        this.service = service;
    }

    @Operation(summary = "The photos and videos to show, in page order",
            description = "Only entries that are on and have a file.")
    @GetMapping("/videos")
    public List<PublicGalleryVideoResponse> videos(HttpServletRequest request) {
        return service.showing(LocaleResolver.resolve(request));
    }
}
