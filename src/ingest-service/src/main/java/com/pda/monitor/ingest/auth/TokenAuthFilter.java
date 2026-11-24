package com.pda.monitor.ingest.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.pda.monitor.ingest.config.IngestProperties;
import com.pda.monitor.ingest.error.ErrorCode;
import com.pda.monitor.ingest.error.ErrorResponse;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Bearer 令牌鉴权（M1 占位）：令牌只从环境变量读取，不记录、不落盘。
 */
@Component
public class TokenAuthFilter extends OncePerRequestFilter {

    public static final String CALLER_ROLE_ATTR = "pda.callerRole";
    public static final String CALLER_ID_ATTR = "pda.callerId";

    private static final Logger LOG = LoggerFactory.getLogger(TokenAuthFilter.class);
    private static final String EVIDENCE_PREFIX = "/evidence";
    private static final String OBJECTS_PREFIX = "/evidence/objects/";
    private static final String BEARER_PREFIX = "Bearer ";

    private final IngestProperties properties;
    private final ObjectMapper objectMapper;

    public TokenAuthFilter(IngestProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        CallerRole required = requiredRole(request.getMethod(), path);
        if (required == null) {
            chain.doFilter(request, response);
            return;
        }
        CallerRole actual = resolveRole(extractToken(request));
        if (actual == null) {
            writeError(response, ErrorCode.UNAUTHENTICATED);
            return;
        }
        if (actual != required) {
            LOG.warn("权限不足：method={}, path={}, caller={}", request.getMethod(), path, actual.callerId());
            writeError(response, ErrorCode.FORBIDDEN);
            return;
        }
        request.setAttribute(CALLER_ROLE_ATTR, actual);
        request.setAttribute(CALLER_ID_ATTR, actual.callerId());
        chain.doFilter(request, response);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith(EVIDENCE_PREFIX);
    }

    private CallerRole requiredRole(String method, String path) {
        if ("POST".equals(method) && "/evidence/batches".equals(path)) {
            return CallerRole.COLLECTOR;
        }
        if ("PUT".equals(method) && path.startsWith(OBJECTS_PREFIX)) {
            return CallerRole.COLLECTOR;
        }
        if (!"GET".equals(method)) {
            return null;
        }
        if ("/evidence".equals(path) || "/evidence/".equals(path)) {
            return CallerRole.OPS;
        }
        if ("/evidence/stats".equals(path) || "/evidence/stats/".equals(path)) {
            return CallerRole.OPS;
        }
        if (path.startsWith(OBJECTS_PREFIX)) {
            return CallerRole.OPS;
        }
        return null;
    }

    private String extractToken(HttpServletRequest request) {
        String header = request.getHeader("Authorization");
        if (header == null || !header.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = header.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private CallerRole resolveRole(String token) {
        if (token == null) {
            return null;
        }
        if (matches(token, properties.collectorToken())) {
            return CallerRole.COLLECTOR;
        }
        if (matches(token, properties.opsToken())) {
            return CallerRole.OPS;
        }
        return null;
    }

    private boolean matches(String presented, String configured) {
        if (configured == null || configured.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                presented.getBytes(StandardCharsets.UTF_8),
                configured.getBytes(StandardCharsets.UTF_8));
    }

    private void writeError(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.httpStatus().value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(),
                new ErrorResponse(code.name(), code.defaultMessage(), null));
    }
}
