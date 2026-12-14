package com.mouse.mes.config.readwrite;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.stereotype.Component;
import org.springframework.core.annotation.Order;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
@Component @Order(Ordered.HIGHEST_PRECEDENCE)
@ConditionalOnProperty(name="mes.readwrite.enabled",havingValue="true")
public class ReadWriteRequestFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        ReadWriteContext.PRIMARY.set(!"GET".equals(request.getMethod()) || "primary".equals(request.getParameter("consistency")));
        ReadWriteContext.REQUEST.set(request.getMethod()+" "+request.getRequestURI());
        try{chain.doFilter(request,response);}finally{ReadWriteContext.clear();}
    }
}
