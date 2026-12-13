package com.mouse.mes.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;

@Component
@ConditionalOnProperty(name = "mes.task2.enabled", havingValue = "true")
public class Task2InstanceFilter extends OncePerRequestFilter {
    private final String instance;

    public Task2InstanceFilter(@Value("${mes.instance-id:default}") String instance) {
        this.instance = instance;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-MouseMES-Instance", instance);
        chain.doFilter(request, response);
    }
}
