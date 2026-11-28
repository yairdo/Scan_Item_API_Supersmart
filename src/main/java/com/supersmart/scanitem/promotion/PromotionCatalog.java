package com.supersmart.scanitem.promotion;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.supersmart.scanitem.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Per-pod cache of the promotions of each branch. Promotions change rarely and every scan needs them, so a short
 * TTL is enough. The cached list holds every promotion that has not ended; the validity window is checked
 * against "now" on every calculation, so a promotion starts and ends on time even while cached.
 */
@Component
public class PromotionCatalog {

    private static final Logger log = LoggerFactory.getLogger(PromotionCatalog.class);

    /** USE_BIG_DECIMAL_FOR_FLOATS: "percent": 12.5 must become BigDecimal 12.5, never a double. */
    private static final ObjectMapper CONFIG_READER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    private final PromotionRepository repository;
    private final Clock clock;
    private final Cache<Long, List<PromotionRule>> byBranch;

    public PromotionCatalog(PromotionRepository repository, Clock clock, AppProperties properties) {
        this.repository = repository;
        this.clock = clock;
        this.byBranch = Caffeine.newBuilder()
                .expireAfterWrite(Duration.ofSeconds(properties.promotions().cacheTtlSeconds()))
                .maximumSize(10_000)
                .build();
    }

    public List<PromotionRule> activeFor(long branchId, Instant moment) {
        return byBranch.get(branchId, this::load).stream()
                .filter(rule -> rule.isActiveAt(moment))
                .toList();
    }

    public void evictAll() {
        byBranch.invalidateAll();
    }

    private List<PromotionRule> load(long branchId) {
        List<PromotionRule> rules = new ArrayList<>();
        for (Promotion p : repository.findNotEndedForBranch(branchId, clock.instant())) {
            try {
                rules.add(new PromotionRule(p.getId(), p.getType(), p.getName(), p.getValidFrom(), p.getValidTo(),
                        CONFIG_READER.readTree(p.getConfig())));
            } catch (JsonProcessingException e) {
                log.warn("Skipping promotion {}: config is not valid JSON", p.getId());
            }
        }
        return List.copyOf(rules);
    }
}
