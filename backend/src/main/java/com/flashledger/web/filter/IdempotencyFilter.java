package com.flashledger.web.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;
import org.springframework.web.util.ContentCachingResponseWrapper;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class IdempotencyFilter extends OncePerRequestFilter {

    private static final Duration KEY_TTL = Duration.ofSeconds(86_400);
    private static final int MAX_KEY_LENGTH = 128;
    private static final String IN_PROGRESS_PREFIX = "IN_PROGRESS:";
    private static final String DONE_PREFIX = "DONE:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public IdempotencyFilter(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this(redisTemplate, objectMapper, Clock.systemUTC());
    }

    @Autowired
    public IdempotencyFilter(StringRedisTemplate redisTemplate, ObjectMapper objectMapper, Clock clock) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.equals("/actuator") || uri.startsWith("/actuator/") || !uri.startsWith("/api/v1/")) {
            return true;
        }
        String method = request.getMethod();
        return !("POST".equalsIgnoreCase(method)
                || "PUT".equalsIgnoreCase(method)
                || "PATCH".equalsIgnoreCase(method));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String rawKey = request.getHeader("Idempotency-Key");
        if (rawKey == null || rawKey.isBlank() || rawKey.trim().length() > MAX_KEY_LENGTH) {
            writeProblem(
                    response,
                    HttpStatus.BAD_REQUEST,
                    "Missing or Invalid Idempotency Key",
                    "Idempotency-Key header is required and must be between 1 and 128 characters.",
                    "missing-idempotency-key",
                    false
            );
            return;
        }

        String idempotencyKey = rawKey.trim();
        CachedBodyRequestWrapper requestWrapper = new CachedBodyRequestWrapper(request);
        String fingerprint = computeFingerprint(requestWrapper);
        String redisKey = "idemp:" + idempotencyKey;

        Boolean claimed = redisTemplate.opsForValue().setIfAbsent(
                redisKey,
                IN_PROGRESS_PREFIX + fingerprint,
                KEY_TTL
        );

        if (Boolean.FALSE.equals(claimed)) {
            handleExistingEntry(response, redisKey, fingerprint);
            return;
        }

        ContentCachingResponseWrapper responseWrapper = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(requestWrapper, responseWrapper);

            int status = responseWrapper.getStatus();
            if (status < 500) {
                String responseBody = new String(responseWrapper.getContentAsByteArray(), StandardCharsets.UTF_8);
                String storedValue = DONE_PREFIX + fingerprint + ":" + status + ":" + responseBody;
                redisTemplate.opsForValue().set(redisKey, storedValue, KEY_TTL);
            } else {
                redisTemplate.delete(redisKey);
            }
        } catch (RuntimeException | ServletException | IOException ex) {
            redisTemplate.delete(redisKey);
            throw ex;
        } finally {
            responseWrapper.copyBodyToResponse();
        }
    }

    private void handleExistingEntry(HttpServletResponse response, String redisKey, String fingerprint)
            throws IOException {
        String existing = redisTemplate.opsForValue().get(redisKey);
        if (existing == null || existing.startsWith(IN_PROGRESS_PREFIX)) {
            writeProblem(
                    response,
                    HttpStatus.CONFLICT,
                    "Request Already In Progress",
                    "A request with this Idempotency-Key is currently being processed.",
                    "idempotency-in-progress",
                    true
            );
            return;
        }

        if (!existing.startsWith(DONE_PREFIX)) {
            writeProblem(
                    response,
                    HttpStatus.CONFLICT,
                    "Invalid Idempotency State",
                    "Unexpected idempotency state encountered for this Idempotency-Key.",
                    "invalid-idempotency-state",
                    true
            );
            return;
        }

        String[] parts = existing.split(":", 4);
        if (parts.length < 4) {
            writeProblem(
                    response,
                    HttpStatus.CONFLICT,
                    "Invalid Idempotency State",
                    "Malformed cached idempotency entry.",
                    "invalid-idempotency-state",
                    true
            );
            return;
        }

        String storedFingerprint = parts[1];
        if (!storedFingerprint.equals(fingerprint)) {
            writeProblem(
                    response,
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Idempotency Payload Mismatch",
                    "Idempotency-Key reused with a different request payload.",
                    "idempotency-payload-mismatch",
                    false
            );
            return;
        }

        int statusCode = Integer.parseInt(parts[2]);
        String cachedBody = parts[3];
        response.setStatus(statusCode);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getOutputStream().write(cachedBody.getBytes(StandardCharsets.UTF_8));
    }

    private String computeFingerprint(CachedBodyRequestWrapper request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String header = request.getMethod().toUpperCase(Locale.ROOT)
                    + ":" + request.getRequestURI()
                    + ":";
            digest.update(header.getBytes(StandardCharsets.UTF_8));
            digest.update(request.getContentAsByteArray());
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private void writeProblem(
            HttpServletResponse response,
            HttpStatus status,
            String title,
            String detail,
            String code,
            boolean includeRetryAfter) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setType(URI.create("https://flashledger.dev/errors/" + code));
        problem.setProperty("code", code);
        problem.setProperty("timestamp", Instant.now(clock));

        response.setStatus(status.value());
        if (includeRetryAfter) {
            response.setHeader("Retry-After", "1");
        }
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), problem);
    }

    private static final class CachedBodyRequestWrapper extends ContentCachingRequestWrapper {

        private final byte[] cachedBody;

        CachedBodyRequestWrapper(HttpServletRequest request) throws IOException {
            super(request);
            this.cachedBody = StreamUtils.copyToByteArray(request.getInputStream());
        }

        @Override
        public byte[] getContentAsByteArray() {
            return cachedBody;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream inputStream = new ByteArrayInputStream(cachedBody);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return inputStream.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // Synchronous in-memory stream
                }

                @Override
                public int read() {
                    return inputStream.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return inputStream.read(b, off, len);
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding() != null ? getCharacterEncoding() : StandardCharsets.UTF_8.name();
            return new BufferedReader(new InputStreamReader(getInputStream(), java.nio.charset.Charset.forName(encoding)));
        }
    }
}
