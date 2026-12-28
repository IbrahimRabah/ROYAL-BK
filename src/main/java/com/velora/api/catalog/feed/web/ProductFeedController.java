package com.velora.api.catalog.feed.web;

import com.velora.api.catalog.feed.service.MetaProductFeedCache;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Product feeds (public)", description = "Product files that ad platforms read on a schedule.")
@RestController
@RequestMapping("/api/v1/feeds")
public class ProductFeedController {

    private static final MediaType XML_UTF8 = new MediaType(MediaType.APPLICATION_XML, StandardCharsets.UTF_8);

    private final MetaProductFeedCache metaFeed;

    public ProductFeedController(MetaProductFeedCache metaFeed) {
        this.metaFeed = metaFeed;
    }

    @Operation(summary = "The product feed for Meta Commerce Manager (RSS XML)",
            description = "One item per variant on sale; g:id is the SKU, the same id the Meta Pixel sends. "
                    + "Up to 10 minutes behind the store.")
    @GetMapping("/meta-products.xml")
    public ResponseEntity<String> meta() {
        return ResponseEntity.ok().contentType(XML_UTF8).body(metaFeed.get());
    }
}
