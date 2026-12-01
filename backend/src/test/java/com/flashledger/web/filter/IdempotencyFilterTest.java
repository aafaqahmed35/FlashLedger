package com.flashledger.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HexFormat;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.json.ProblemDetailJacksonMixin;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.StreamUtils;

@ExtendWith(MockitoExtension.class)
class IdempotencyFilterTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T17:15:00Z");

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private ObjectMapper objectMapper;
    private IdempotencyFilter filter;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .addMixIn(ProblemDetail.class, ProblemDetailJacksonMixin.class);
        filter = new IdempotencyFilter(redisTemplate, objectMapper, Clock.fixed(FIXED_NOW, ZoneOffset.UTC));
    }

    @Test
    void returns400WhenIdempotencyKeyHeaderIsMissing() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/holds");
        request.setContent("{\"itemId\":\"1\"}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(400);
        JsonNode problem = objectMapper.readTree(response.getContentAsString());
        assertThat(problem.get("status").asInt()).isEqualTo(400);
        assertThat(problem.get("code").asText()).isEqualTo("missing-idempotency-key");
    }

    @Test
    void returns409WhenKeyIsCurrentlyInProgress() throws Exception {
        String body = "{\"itemId\":\"abc\"}";
        String fp = sha256("POST:/api/v1/holds:" + body);
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("idemp:key-1", "IN_PROGRESS:" + fp, Duration.ofSeconds(86_400)))
                .thenReturn(false);
        when(valueOperations.get("idemp:key-1")).thenReturn("IN_PROGRESS:" + fp);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/holds");
        request.addHeader("Idempotency-Key", "key-1");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(409);
        assertThat(response.getHeader("Retry-After")).isEqualTo("1");
    }

    @Test
    void returns422WhenKeyReusedWithDifferentPayload() throws Exception {
        String body = "{\"quantity\":2}";
        String incomingFp = sha256("POST:/api/v1/holds:" + body);
        String previousFp = sha256("POST:/api/v1/holds:{\"quantity\":1}");

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("idemp:key-2", "IN_PROGRESS:" + incomingFp, Duration.ofSeconds(86_400)))
                .thenReturn(false);
        when(valueOperations.get("idemp:key-2"))
                .thenReturn("DONE:" + previousFp + ":201:{\"id\":\"hold-1\"}");

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/holds");
        request.addHeader("Idempotency-Key", "key-2");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(422);
        JsonNode problem = objectMapper.readTree(response.getContentAsString());
        assertThat(problem.get("code").asText()).isEqualTo("idempotency-payload-mismatch");
    }

    @Test
    void replaysCached201ResponseWithoutInvokingController() throws Exception {
        String body = "{\"quantity\":1}";
        String fp = sha256("POST:/api/v1/holds:" + body);
        String cachedJson = "{\"id\":\"hold-1\",\"status\":\"ACTIVE\"}";

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("idemp:key-3", "IN_PROGRESS:" + fp, Duration.ofSeconds(86_400)))
                .thenReturn(false);
        when(valueOperations.get("idemp:key-3"))
                .thenReturn("DONE:" + fp + ":201:" + cachedJson);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/holds");
        request.addHeader("Idempotency-Key", "key-3");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        final boolean[] chainCalled = {false};

        filter.doFilter(request, response, (req, res) -> chainCalled[0] = true);

        assertThat(chainCalled[0]).isFalse();
        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentType()).startsWith("application/json");
        assertThat(response.getContentAsString()).isEqualTo(cachedJson);
    }

    @Test
    void cachesResponseAndAllowsDownstreamBodyReadOnSuccess() throws Exception {
        String body = "{\"referenceId\":\"REF-1\"}";
        String fp = sha256("POST:/api/v1/transfers:" + body);
        String responseJson = "{\"id\":\"je-1\",\"status\":\"POSTED\"}";

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("idemp:key-4", "IN_PROGRESS:" + fp, Duration.ofSeconds(86_400)))
                .thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        request.addHeader("Idempotency-Key", "key-4");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            byte[] downstreamBody = StreamUtils.copyToByteArray(((HttpServletRequest) req).getInputStream());
            assertThat(new String(downstreamBody, StandardCharsets.UTF_8)).isEqualTo(body);
            res.setContentType("application/json");
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(201);
            res.getWriter().write(responseJson);
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(201);
        assertThat(response.getContentAsString()).isEqualTo(responseJson);
        verify(valueOperations).set(
                "idemp:key-4",
                "DONE:" + fp + ":201:" + responseJson,
                Duration.ofSeconds(86_400)
        );
        verify(redisTemplate, never()).delete("idemp:key-4");
    }

    @Test
    void deletesKeyWhenDownstreamReturns5xx() throws Exception {
        String body = "{\"referenceId\":\"REF-500\"}";
        String fp = sha256("POST:/api/v1/transfers:" + body);

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(valueOperations.setIfAbsent("idemp:key-5", "IN_PROGRESS:" + fp, Duration.ofSeconds(86_400)))
                .thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        request.addHeader("Idempotency-Key", "key-5");
        request.setContent(body.getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();

        FilterChain chain = (req, res) -> {
            ((jakarta.servlet.http.HttpServletResponse) res).setStatus(503);
            res.getWriter().write("{\"status\":503}");
        };

        filter.doFilter(request, response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        verify(redisTemplate).delete("idemp:key-5");
        verify(valueOperations, never()).set(eq("idemp:key-5"), any(), any());
    }

    @Test
    void skipsGetAndActuatorRequests() {
        MockHttpServletRequest getReq = new MockHttpServletRequest("GET", "/api/v1/items");
        MockHttpServletRequest actuatorReq = new MockHttpServletRequest("POST", "/actuator/prometheus");

        assertThat(filter.shouldNotFilter(getReq)).isTrue();
        assertThat(filter.shouldNotFilter(actuatorReq)).isTrue();
    }

    private static String sha256(String input) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(input.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(digest);
    }
}
