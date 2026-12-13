package com.mouse.mes.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.entity.Product;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.List;
import java.util.function.Supplier;

/** Shared product-detail cache. A revision fences out fills started before a write. */
@Service
@ConditionalOnProperty(name = "mes.product-cache.enabled", havingValue = "true")
public class ProductCache {
    private static final Logger log = LoggerFactory.getLogger(ProductCache.class);
    private static final DefaultRedisScript<List> READ = new DefaultRedisScript<>(
            "return {redis.call('GET',KEYS[1]) or '0',redis.call('GET',KEYS[2]) or ''}", List.class);
    private static final DefaultRedisScript<Long> FILL = new DefaultRedisScript<>("""
            if (redis.call('GET',KEYS[1]) or '0') ~= ARGV[1] then return 0 end
            redis.call('SET',KEYS[2],ARGV[2],'EX',ARGV[3])
            return 1
            """, Long.class);
    private static final DefaultRedisScript<Long> INVALIDATE = new DefaultRedisScript<>("""
            redis.call('INCR',KEYS[1])
            redis.call('DEL',KEYS[2])
            return 1
            """, Long.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper json;
    private final long ttlSeconds;
    private final String prefix;

    public ProductCache(StringRedisTemplate redis, ObjectMapper json,
                        @Value("${mes.product-cache.ttl-seconds:300}") long ttlSeconds,
                        @Value("${mes.product-cache.prefix:mousemes:product}") String prefix) {
        if (ttlSeconds < 1 || prefix.isBlank()) throw new IllegalArgumentException("Invalid product cache configuration");
        this.redis = redis;
        this.json = json;
        this.ttlSeconds = ttlSeconds;
        this.prefix = prefix;
    }

    private List<String> keys(Long id) {
        return List.of(prefix + ":" + id + ":revision", prefix + ":" + id + ":detail");
    }

    public Product findById(Long id, Supplier<Product> database) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            trace(id, "BYPASS_TRANSACTION");
            return database.get();
        }
        String revision;
        try {
            List<?> snapshot = redis.execute(READ, keys(id));
            if (snapshot == null || snapshot.size() != 2) throw new IllegalStateException("Invalid cache snapshot");
            revision = snapshot.get(0).toString();
            String value = snapshot.get(1).toString();
            if (!value.isEmpty()) {
                Product cached = json.readValue(value, Product.class);
                trace(id, "HIT");
                return cached;
            }
        } catch (Exception error) {
            log.warn("Product cache unavailable for id={}, reading MySQL ({})", id, error.getClass().getSimpleName());
            trace(id, "BYPASS");
            return database.get();
        }

        trace(id, "MISS");
        Product product = database.get();
        if (product != null) {
            try {
                Long stored = redis.execute(FILL, keys(id), revision, json.writeValueAsString(product), Long.toString(ttlSeconds));
                if (!Long.valueOf(1).equals(stored)) log.info("Product cache fill discarded after concurrent write id={}", id);
            } catch (Exception error) {
                log.warn("Product cache fill failed id={} ({})", id, error.getClass().getSimpleName());
            }
        }
        return product;
    }

    /** Failing before the database mutation prevents writes during a Redis outage. */
    public void beforeWrite(Long id) {
        if (id != null) invalidate(id);
    }

    public void afterWrite(Long id) {
        if (id == null) return;
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    invalidate(id);
                }
            });
        } else {
            invalidate(id);
        }
    }

    private void invalidate(Long id) {
        redis.execute(INVALIDATE, keys(id));
        log.info("Product cache INVALIDATE id={}", id);
    }

    private void trace(Long id, String result) {
        log.info("Product cache {} id={}", result, id);
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes request
                && request.getResponse() != null) {
            request.getResponse().setHeader("X-MouseMES-Cache", result);
        }
    }
}
