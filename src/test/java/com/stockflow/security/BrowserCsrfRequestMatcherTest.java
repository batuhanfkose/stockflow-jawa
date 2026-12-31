package com.stockflow.security;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class BrowserCsrfRequestMatcherTest {

    private final BrowserCsrfRequestMatcher matcher = new BrowserCsrfRequestMatcher();

    @Test
    void safeMethodsAreNeverChecked() {
        for (String method : new String[] {"GET", "HEAD", "TRACE", "OPTIONS"}) {
            MockHttpServletRequest request = request(method);
            request.addHeader("Origin", "https://example.com");

            assertThat(matcher.matches(request)).as(method).isFalse();
        }
    }

    @Test
    void scriptedClientWritesAreNotChecked() {
        MockHttpServletRequest request = request("POST");
        request.setCookies(new Cookie("XSRF-TOKEN", "value"));

        assertThat(matcher.matches(request)).isFalse();
    }

    @Test
    void originHeaderMarksABrowser() {
        MockHttpServletRequest request = request("POST");
        request.addHeader("Origin", "https://example.com");

        assertThat(matcher.matches(request)).isTrue();
    }

    @Test
    void fetchMetadataMarksABrowser() {
        MockHttpServletRequest request = request("PUT");
        request.addHeader("Sec-Fetch-Site", "same-origin");

        assertThat(matcher.matches(request)).isTrue();
    }

    @Test
    void sessionCookieMarksABrowser() {
        MockHttpServletRequest request = request("DELETE");
        request.setCookies(new Cookie("JSESSIONID", "value"));

        assertThat(matcher.matches(request)).isTrue();
    }

    private static MockHttpServletRequest request(String method) {
        return new MockHttpServletRequest(method, "/api/v1/orders");
    }
}
