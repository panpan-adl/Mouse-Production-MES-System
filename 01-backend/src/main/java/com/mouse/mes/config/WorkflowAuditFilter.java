package com.mouse.mes.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mouse.mes.dto.LoginResponse;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** One request outcome per business mutation; never stores bodies or credentials. */
@Component
public class WorkflowAuditFilter extends OncePerRequestFilter {
    private final JdbcTemplate db;
    private final ObjectMapper json;
    public WorkflowAuditFilter(JdbcTemplate db, ObjectMapper json) { this.db=db; this.json=json; }
    @Override protected boolean shouldNotFilter(HttpServletRequest r) {
        return !java.util.Set.of("POST","PUT","PATCH","DELETE").contains(r.getMethod())
            || !r.getRequestURI().matches("/api/(orders(?:/.*)?|purchase-order(?:/.*)?|mes/(?:reports|documents)(?:/.*)?)");
    }
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
            throws ServletException,IOException {
        var wrapped=new ContentCachingResponseWrapper(response);
        boolean completed=false;
        try { chain.doFilter(request,wrapped); completed=true; }
        finally {
            try {
                Object identity=request.getAttribute("userInfo");
                if(identity!=null) {
                    LoginResponse actor=json.convertValue(identity,LoginResponse.class);
                    byte[] body=wrapped.getContentAsByteArray();
                    com.fasterxml.jackson.databind.JsonNode result=null;
                    try { if(body.length>0) result=json.readTree(body); }
                    catch(IOException ignored) { /* HTTP status still provides an audit outcome. */ }
                    int code=result!=null&&result.has("code")?result.path("code").asInt():wrapped.getStatus();
                    if(!completed) code=500;
                    boolean success=completed&&wrapped.getStatus()<400&&code==200;
                    String path=request.getRequestURI();
                    String objectId=path.replaceFirst("^/api/", "");
                    if(result!=null&&result.path("data").path("id").isIntegralNumber())
                        objectId+="#"+result.path("data").path("id").asLong();
                    else if(result!=null&&result.path("data").isIntegralNumber())
                        objectId+="#"+result.path("data").asLong();
                    db.update("INSERT INTO t_operation_log(user_id,user_code,username,module,operation,method,request_url,operate_ip,operate_time,status,error_msg) VALUES(?,?,?,?,?,?,?,?,NOW(),?,?)",
                        actor.getId(),actor.getUserCode(),actor.getUsername(),"业务流程",objectId.substring(0,Math.min(100,objectId.length())),
                        request.getMethod(),path,request.getRemoteAddr(),success?1:0,success?null:(completed?"HTTP="+wrapped.getStatus():"EXCEPTION")+";业务码="+code);
                }
            } catch(Exception auditError) {
                logger.error("Business audit could not be persisted",auditError);
            } finally { wrapped.copyBodyToResponse(); }
        }
    }
}
