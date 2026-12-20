package com.velora.api.gallery.repository;

import com.velora.api.gallery.domain.GalleryVideo;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GalleryVideoRepository extends JpaRepository<GalleryVideo, Long> {

    List<GalleryVideo> findByActiveTrueAndVideoKeyNotNullOrderByPositionAscIdAsc();

    List<GalleryVideo> findAllByOrderByPositionAscIdAsc();
}
