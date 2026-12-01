package com.flashledger.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T17:20:00Z");

    @Mock
    private StringRedisTemplate redisTemplate;

    private ObjectMapper objectMapper;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class);
        filter = new RateLimitFilter(redisTemplate, objectMapper, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    @SuppressWarnings("unchecked")
    void allowsRequestAndAttachesRateLimitHeaders() throws Exception {
        when(redisTemplate.execute(
                any(RedisScript.class),
                eq(List.of("rate:client-123")),
                eq("100"),
                eq("50"),
                eq(String.valueOf(FIXED_NOW.toEpochMilli())),
                eq("1"),
                eq("10000")
        )).thenReturn(List.of(1L, 99L));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/holds");
        request.addHeader("X-Client-Id", "client-123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isTrue();
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("99");
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsBurstWith429AndRetryAfterWhenBucketExhausted() throws Exception {
        when(redisTemplate.execute(
                any(RedisScript.class),
                eq(List.of("rate:10.0.0.5")),
                eq("100"),
                eq("50"),
                eq(String.valueOf(FIXED_NOW.toEpochMilli())),
                eq("1"),
                eq("10000")
        )).thenReturn(List.of(0L, 0L));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        request.setRemoteAddr("10.0.0.5");
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isEqualTo("1");
        assertThat(response.getHeader("X-RateLimit-Limit")).isEqualTo("100");
        assertThat(response.getHeader("X-RateLimit-Remaining")).isEqualTo("0");

        JsonNode problem = objectMapper.readTree(response.getContentAsString());
        assertThat(problem.get("status").asInt()).isEqualTo(429);
        assertThat(problem.get("code").asText()).isEqualTo("rate-limit-exceeded");
    }

    @Test
    void exemptsActuatorEndpointsAndOrdersBeforeIdempotencyFilter() {
        MockHttpServletRequest healthReq = new MockHttpServletRequest("GET", "/actuator/health");
        MockHttpServletRequest promReq = new MockHttpServletRequest("GET", "/actuator/prometheus");

        assertThat(filter.shouldNotFilter(healthReq)).isTrue();
        assertThat(filter.shouldNotFilter(promReq)).isTrue();

        int rateOrder = RateLimitFilter.class.getAnnotation(Order.class).value();
        int idempOrder = IdempotencyFilter.class.getAnnotation(Order.class).value();
        assertThat(rateOrder).isLessThan(idempOrder);
    }
}
