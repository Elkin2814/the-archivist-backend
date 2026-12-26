package com.thearchivist.api.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ApiGuardFilterTest {

    private static final class MovingClock extends Clock {
        Instant now = Instant.parse("2026-12-22T10:00:10Z");

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }

    private final MovingClock clock = new MovingClock();
    private final ApiGuardFilter filter = new ApiGuardFilter(clock, 10, 3, 1_000);

    private MockHttpServletResponse call(String method, String path, String ip, int bodyBytes) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setRemoteAddr(ip);
        if (bodyBytes > 0) request.setContent(new byte[bodyBytes]);
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }

    @Test
    void costlyRoutesHaveALowerLimitAndRecoverTheNextMinute() throws Exception {
        for (int i = 0; i < 3; i++) assertEquals(200, call("GET", "/players/x/summary", "1.1.1.1", 0).getStatus());
        MockHttpServletResponse blocked = call("GET", "/players/x/summary", "1.1.1.1", 0);
        assertEquals(429, blocked.getStatus());
        assertEquals("50", blocked.getHeader("Retry-After"));
        assertEquals(200, call("GET", "/stats/leaders", "1.1.1.1", 0).getStatus(), "lo barato sigue abierto");
        assertEquals(200, call("GET", "/players/x/summary", "2.2.2.2", 0).getStatus(), "otro visitante no paga por este");
        clock.now = clock.now.plusSeconds(60);
        assertEquals(200, call("GET", "/players/x/summary", "1.1.1.1", 0).getStatus());
    }

    @Test
    void theGeneralLimitCountsEverything() throws Exception {
        for (int i = 0; i < 10; i++) call("GET", "/stats/leaders", "3.3.3.3", 0);
        assertEquals(429, call("GET", "/stats/leaders", "3.3.3.3", 0).getStatus());
        assertEquals(200, call("GET", "/actuator/health", "3.3.3.3", 0).getStatus(), "la salud del servicio nunca se bloquea");
    }

    @Test
    void rejectsBigBodiesAndAddsSecurityHeaders() throws Exception {
        assertEquals(413, call("POST", "/ai/ask", "4.4.4.4", 1_001).getStatus());
        MockHttpServletResponse ok = call("GET", "/leaders", "4.4.4.4", 0);
        assertEquals("nosniff", ok.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", ok.getHeader("X-Frame-Options"));
        assertNotNull(ok.getHeader("Content-Security-Policy"));
    }

    @Test
    void ipv6IsCountedByHousehold() {
        assertEquals(RequestGuard.visitor("2001:db8:1:2:aaaa::1"), RequestGuard.visitor("2001:db8:1:2:bbbb::9"));
        assertNotEquals(RequestGuard.visitor("2001:db8:1:2::1"), RequestGuard.visitor("2001:db8:1:3::1"));
        assertEquals("10.0.0.1", RequestGuard.visitor("10.0.0.1"));
    }
}
