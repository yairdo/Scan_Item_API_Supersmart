package com.supersmart.scanitem.promotion;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PromotionRepository extends JpaRepository<Promotion, Long> {

    /** Branch-specific and chain-wide promotions that have not ended yet (future ones included, filtered later). */
    @Query("""
            select p from Promotion p
            where (p.branchId = :branchId or p.branchId is null)
              and p.validTo > :now
            order by p.id
            """)
    List<Promotion> findNotEndedForBranch(@Param("branchId") long branchId, @Param("now") Instant now);
}
