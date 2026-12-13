package com.mouse.mes.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.entity.Product;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.List;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProductCacheTest {
    private StringRedisTemplate redis;
    private ProductCache cache;
    private final ObjectMapper json = new ObjectMapper();
    private final List<String> keys = List.of("test:7:revision", "test:7:detail");

    @BeforeEach void setup() {
        redis = mock(StringRedisTemplate.class);
        cache = new ProductCache(redis, json, 300, "test");
    }

    @AfterEach void cleanup() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    private Product product() {
        Product product = new Product();
        product.setId(7L);
        product.setProductName("鼠标");
        return product;
    }

    @Test void hitDoesNotReadTheDatabase() throws Exception {
        when(redis.execute(any(RedisScript.class), eq(keys))).thenReturn(List.of("1", json.writeValueAsString(product())));
        Supplier<Product> database = mock(Supplier.class);
        assertEquals("鼠标", cache.findById(7L, database).getProductName());
        verifyNoInteractions(database);
    }

    @Test void missLoadsTheDatabaseAndFencesTheFillByRevision() {
        when(redis.execute(any(RedisScript.class), eq(keys))).thenReturn(List.of("4", ""));
        when(redis.execute(any(RedisScript.class), eq(keys), eq("4"), anyString(), eq("300"))).thenReturn(0L);
        Product product = product();
        assertSame(product, cache.findById(7L, () -> product));
        verify(redis).execute(any(RedisScript.class), eq(keys), eq("4"), anyString(), eq("300"));
    }

    @Test void mutationInvalidatesBeforeWriteAndAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        cache.beforeWrite(7L);
        cache.afterWrite(7L);
        verify(redis, times(1)).execute(any(RedisScript.class), eq(keys));
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
        verify(redis, times(2)).execute(any(RedisScript.class), eq(keys));
    }

    @Test void rollbackDoesNotRunTheCommitInvalidation() {
        TransactionSynchronizationManager.initSynchronization();
        cache.beforeWrite(7L);
        cache.afterWrite(7L);
        TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCompletion(1));
        verify(redis, times(1)).execute(any(RedisScript.class), eq(keys));
    }

    @Test void redisReadFailureFallsBackButWritesFailBeforeMutation() {
        when(redis.execute(any(RedisScript.class), eq(keys))).thenThrow(new RedisConnectionFailureException("offline"));
        Product product = product();
        assertSame(product, cache.findById(7L, () -> product));
        assertThrows(RedisConnectionFailureException.class, () -> cache.beforeWrite(7L));
    }

    @Test void transactionalReadsDoNotPublishUncommittedData() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        Product product = product();
        assertSame(product, cache.findById(7L, () -> product));
        verifyNoInteractions(redis);
    }
}
