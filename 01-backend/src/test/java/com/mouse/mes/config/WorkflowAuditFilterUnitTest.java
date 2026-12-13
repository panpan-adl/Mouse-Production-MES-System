package com.mouse.mes.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.dto.LoginResponse;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkflowAuditFilterUnitTest {
    @Test void recordsThrownFailureRatherThanSuccessfulDefaultHttpStatus() throws Exception {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var filter=new WorkflowAuditFilter(db,new ObjectMapper());
        var request=new MockHttpServletRequest("POST","/api/orders");
        var actor=new LoginResponse();actor.setId(7L);actor.setUserCode("107001");actor.setUsername("sales");request.setAttribute("userInfo",actor);
        assertThrows(jakarta.servlet.ServletException.class,()->filter.doFilter(request,new MockHttpServletResponse(),(req,res)->{throw new jakarta.servlet.ServletException("sensitive details omitted");}));
        verify(db).update(anyString(),eq(7L),eq("107001"),eq("sales"),eq("业务流程"),eq("orders"),eq("POST"),eq("/api/orders"),anyString(),eq(0),eq("EXCEPTION;业务码=500"));
    }
    @Test void preservesResponseAndRecordsExactlyOneSuccessWithoutCredentials() throws Exception {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var filter=new WorkflowAuditFilter(db,new ObjectMapper());
        var request=new MockHttpServletRequest("POST","/api/orders");
        var response=new MockHttpServletResponse();
        var actor=new LoginResponse(); actor.setId(7L);actor.setUserCode("107001");actor.setUsername("sales");actor.setToken("SECRET");
        filter.doFilter(request,response,(req,res)->{
            req.setAttribute("userInfo",actor);
            res.getWriter().write("{\"code\":200,\"data\":{\"id\":17}}");
        });
        assertTrue(response.getContentAsString().contains("17"));
        verify(db,times(1)).update(anyString(),eq(7L),eq("107001"),eq("sales"),eq("业务流程"),eq("orders#17"),eq("POST"),eq("/api/orders"),anyString(),eq(1),isNull());
        verifyNoMoreInteractions(db);
    }
    @Test void recordsPermissionFailureWithEmptyResponse() throws Exception {
        JdbcTemplate db=mock(JdbcTemplate.class);
        var filter=new WorkflowAuditFilter(db,new ObjectMapper());
        var request=new MockHttpServletRequest("PUT","/api/orders/17/confirm");
        var response=new MockHttpServletResponse();
        var actor=new LoginResponse();actor.setId(3L);actor.setUserCode("103001");actor.setUsername("worker");
        filter.doFilter(request,response,(req,res)->{
            req.setAttribute("userInfo",actor); ((jakarta.servlet.http.HttpServletResponse)res).setStatus(403);
        });
        verify(db).update(anyString(),eq(3L),eq("103001"),eq("worker"),eq("业务流程"),eq("orders/17/confirm"),eq("PUT"),eq("/api/orders/17/confirm"),anyString(),eq(0),eq("HTTP=403;业务码=403"));
    }
}
