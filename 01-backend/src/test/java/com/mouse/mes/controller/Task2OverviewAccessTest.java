package com.mouse.mes.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.service.ProductCache;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Task2OverviewAccessTest {
    private MockHttpServletRequest actor(int role) {
        var request = new MockHttpServletRequest();
        request.setAttribute("userInfo", Map.of("roleId",role));
        return request;
    }
    @Test void ordinaryEmployeeCannotReadLiveServerEvidence() {
        var controller=new Task2InstanceController(new ObjectMapper(),"node-a");
        assertEquals(403,assertThrows(ResponseStatusException.class,()->controller.live(null,actor(5))).getStatusCode().value());
    }
    @Test void anonymousCannotReadHistoricalEvidence() {
        var controller=new Task2InstanceController(new ObjectMapper(),"node-a");
        assertEquals(403,assertThrows(ResponseStatusException.class,()->controller.evidence(new MockHttpServletRequest())).getStatusCode().value());
    }
    @Test void cacheEvictionIsScopedToSelectedProduct() {
        var controller=new Task2InstanceController(new ObjectMapper(),"node-a");
        var cache=mock(ProductCache.class);
        ReflectionTestUtils.setField(controller,"productCache",cache);
        controller.evict(21,actor(9));
        verify(cache).beforeWrite(21L);
        verifyNoMoreInteractions(cache);
    }
    @Test void invalidProductCannotClearCache() {
        var controller=new Task2InstanceController(new ObjectMapper(),"node-a");
        var cache=mock(ProductCache.class);
        ReflectionTestUtils.setField(controller,"productCache",cache);
        assertEquals(400,assertThrows(ResponseStatusException.class,()->controller.evict(-1,actor(9))).getStatusCode().value());
        verifyNoInteractions(cache);
    }
}
