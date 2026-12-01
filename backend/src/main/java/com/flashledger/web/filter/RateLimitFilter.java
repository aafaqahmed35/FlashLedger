package com.flashledger.web.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RateLimitFilter extends OncePerRequestFilter {

    static final int CAPACITY = 100;
    static final int REFILL_RATE_PER_SEC = 50;
    static final int KEY_TTL_MILLIS = 10_000;

    private static final String TOKEN_BUCKET_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local refillRate = tonumber(ARGV[2])
            local nowMillis = tonumber(ARGV[3])
            local requested = tonumber(ARGV[4])
            local ttlMs = tonumber(ARGV[5])

            local bucket = redis.call('HMGET', key, 'tokens', 'last_refill_ms')
            local tokens = tonumber(bucket[1])
            local lastRefill = tonumber(bucket[2])

            if tokens == nil or lastRefill == nil then
                tokens = capacity
                lastRefill = nowMillis
            else
                local elapsed = math.max(0, nowMillis - lastRefill)
                local refilled = (elapsed * refillRate) / 1000.0
                tokens = math.min(capacity, tokens + refilled)
                lastRefill = nowMillis
            end

            local allowed = 0
            if tokens >= requested then
                tokens = tokens - requested
                allowed = 1
            end

            redis.call('HSET', key, 'tokens', tostring(tokens), 'last_refill_ms', tostring(lastRefill))
            redis.call('PEXPIRE', key, ttlMs)

            return { allowed, math.floor(tokens) }
            """;

    private static final DefaultRedisScript<List> RATE_LIMIT_SCRIPT = createScript();

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public RateLimitFilter(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this(redisTemplate, objectMapper, Clock.systemUTC());
    }

    @Autowired
    public RateLimitFilter(StringRedisTemplate redisTemplate, ObjectMapper objectMapper, Clock clock) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    private static DefaultRedisScript<List> createScript() {
        DefaultRedisScript<List> script = new DefaultRedisScript<>();
        script.setScriptText(TOKEN_BUCKET_LUA);
        script.setResultType(List.class);
        return script;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null || uri.equals("/actuator") || uri.startsWith("/actuator/")) {
            return true;
        }
        return !uri.startsWith("/api/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String clientId = resolveClientId(request);
        String rateKey = "rate:" + clientId;
        long nowMillis = clock.millis();

        @SuppressWarnings("unchecked")
        List<Object> result = redisTemplate.execute(
                RATE_LIMIT_SCRIPT,
                List.of(rateKey),
                String.valueOf(CAPACITY),
                String.valueOf(REFILL_RATE_PER_SEC),
                String.valueOf(nowMillis),
                "1",
                String.valueOf(KEY_TTL_MILLIS)
        );

        long allowed = (result != null && !result.isEmpty()) ? ((Number) result.get(0)).longValue() : 1L;
        long remaining = (result != null && result.size() > 1)
                ? Math.max(0L, ((Number) result.get(1)).longValue())
                : CAPACITY;

        response.setHeader("X-RateLimit-Limit", String.valueOf(CAPACITY));
        response.setHeader("X-RateLimit-Remaining", String.valueOf(remaining));

        if (allowed == 0L) {
            writeRateLimitedResponse(response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    private String resolveClientId(HttpServletRequest request) {
        String header = request.getHeader("X-Client-Id");
        if (header != null && !header.isBlank()) {
            return header.trim();
        }
        String remoteAddr = request.getRemoteAddr();
        return (remoteAddr != null && !remoteAddr.isBlank()) ? remoteAddr : "unknown";
    }

    private void writeRateLimitedResponse(HttpServletResponse response) throws IOException {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.TOO_MANY_REQUESTS,
                "Rate limit exceeded. Please retry after 1 second."
        );
        problem.setTitle("Too Many Requests");
        problem.setType(URI.create("https://flashledger.dev/errors/rate-limit-exceeded"));
        problem.setProperty("code", "rate-limit-exceeded");
        problem.setProperty("timestamp", Instant.now(clock));

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader("Retry-After", "1");
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        objectMapper.writeValue(response.getOutputStream(), problem);
    }
}
