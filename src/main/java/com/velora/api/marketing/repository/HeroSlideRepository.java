package com.velora.api.marketing.repository;

import com.velora.api.marketing.domain.HeroSlide;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HeroSlideRepository extends JpaRepository<HeroSlide, Long> {

    List<HeroSlide> findByActiveTrueOrderByPositionAscIdAsc();

    List<HeroSlide> findAllByOrderByPositionAscIdAsc();
}
