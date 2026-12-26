package com.velora.api.catalog.label.repository;

import com.velora.api.catalog.label.domain.ProductLabel;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ProductLabelRepository extends JpaRepository<ProductLabel, Long> {

    List<ProductLabel> findAllByOrderByPositionAscIdAsc();

    List<ProductLabel> findByActiveTrueOrderByPositionAscIdAsc();

    /** [labelId, number of products not archived]; a label with none is absent. */
    @Query("select l.id, count(p.id) from Product p join p.labels l where p.archivedAt is null group by l.id")
    List<Object[]> countProducts();
}
