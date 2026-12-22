package com.pizza.service;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/** Fault injection for demos and tests: the write is saved, but the customer gets a gateway timeout. */
@Component
public class DropResponsesFilter extends OncePerRequestFilter {
    private final AtomicInteger remaining;

    DropResponsesFilter(@Value("${pizza.drop-responses}") int count) {
        remaining = new AtomicInteger(count);
    }

    public void dropNext(int count) {
        remaining.set(count);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getMethod().equals("GET") || remaining.getAndUpdate(n -> Math.max(0, n - 1)) == 0) {
            chain.doFilter(request, response);
            return;
        }
        chain.doFilter(request, new ContentCachingResponseWrapper(response)); // never copied to the client
        response.reset();
        response.setStatus(HttpServletResponse.SC_GATEWAY_TIMEOUT);
    }
}
