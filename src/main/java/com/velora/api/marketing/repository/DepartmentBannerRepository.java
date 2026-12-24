package com.velora.api.marketing.repository;

import com.velora.api.marketing.domain.Department;
import com.velora.api.marketing.domain.DepartmentBanner;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DepartmentBannerRepository extends JpaRepository<DepartmentBanner, Department> {
}
