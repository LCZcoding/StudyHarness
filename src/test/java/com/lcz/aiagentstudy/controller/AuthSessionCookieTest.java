package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.service.AuthService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import com.lcz.aiagentstudy.web.GlobalExceptionHandler;
import com.lcz.aiagentstudy.web.SessionCookie;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.ServletWebServerFactoryAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(classes = AuthSessionCookieTest.Fixture.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.profiles.active=auth-cookie-test", "server.address=127.0.0.1"})
class AuthSessionCookieTest {
    private static final UUID USER_ID = UUID.fromString("aefe0326-aeea-4217-9193-be7a573aa7f2");
    private static final long IDLE_SECONDS = Duration.ofDays(15).toSeconds();

    @LocalServerPort int port;

    @Test
    void persistentCookieRenewsOnAuthenticatedRequestsAndLogoutClearsIt() throws Exception {
        try (HttpClient browser = HttpClient.newHttpClient()) {
            HttpResponse<String> login = login(browser);
            HttpCookie initial = cookie(login);
            assertEquals(IDLE_SECONDS, initial.getMaxAge());
            assertEquals("/api", initial.getPath());
            assertTrue(initial.isHttpOnly());

            // Simulate a subsequent browser process sending the stored cookie.
            try (HttpClient reopenedBrowser = HttpClient.newHttpClient()) {
                HttpResponse<String> profile = send(reopenedBrowser, request("/auth/session").GET(), initial);
                assertEquals(200, profile.statusCode());
                assertTrue(profile.body().contains("\"username\":\"learner\""));
                assertEquals("no-store", profile.headers().firstValue("Cache-Control").orElseThrow());
                HttpCookie renewed = cookie(profile);
                assertEquals(initial.getValue(), renewed.getValue());
                assertEquals(IDLE_SECONDS, renewed.getMaxAge());
                assertEquals(initial.getPath(), renewed.getPath());
                assertTrue(renewed.isHttpOnly());

                HttpResponse<String> active = send(reopenedBrowser, request("/test/idle").GET(), renewed);
                assertEquals(Long.toString(IDLE_SECONDS), active.body());
                assertEquals(IDLE_SECONDS, cookie(active).getMaxAge());

                HttpResponse<String> logout = send(reopenedBrowser,
                        request("/auth/logout").POST(HttpRequest.BodyPublishers.noBody()), renewed);
                assertEquals(204, logout.statusCode());
                HttpCookie cleared = cookie(logout);
                assertEquals(0, cleared.getMaxAge());
                assertEquals(initial.getPath(), cleared.getPath());

                HttpResponse<String> afterLogout = send(reopenedBrowser, request("/auth/session").GET(), renewed);
                assertEquals(401, afterLogout.statusCode());
                assertTrue(afterLogout.headers().allValues("Set-Cookie").isEmpty());
            }
        }
    }

    @Test
    void expiredServerSessionIsNotRenewed() throws Exception {
        try (HttpClient browser = HttpClient.newHttpClient()) {
            HttpCookie initial = cookie(login(browser));
            HttpResponse<String> shortened = send(browser, request("/test/idle?shorten=true").GET(), initial);
            assertEquals(200, shortened.statusCode());

            Thread.sleep(Duration.ofMillis(1200));

            HttpResponse<String> expired = send(browser, request("/auth/session").GET(), initial);
            assertEquals(401, expired.statusCode());
            assertTrue(expired.headers().allValues("Set-Cookie").isEmpty());
        }
    }

    private HttpResponse<String> login(HttpClient browser) throws Exception {
        HttpResponse<String> response = send(browser, request("/auth/login")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"learner\",\"password\":\"test-password\"}")), null);
        assertEquals(200, response.statusCode());
        return response;
    }

    private HttpRequest.Builder request(String pathAndQuery) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api" + pathAndQuery))
                .timeout(Duration.ofSeconds(5));
    }

    private static HttpResponse<String> send(HttpClient browser, HttpRequest.Builder request, HttpCookie cookie)
            throws Exception {
        if (cookie != null) {
            request.header("Cookie", cookie.getName() + "=" + cookie.getValue());
        }
        return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static HttpCookie cookie(HttpResponse<?> response) {
        assertEquals(1, response.headers().allValues("Set-Cookie").size());
        String header = response.headers().firstValue("Set-Cookie").orElseThrow();
        assertTrue(header.contains("SameSite=Lax"));
        return HttpCookie.parse(header).getFirst();
    }

    @Configuration(proxyBeanMethods = false)
    @Profile("auth-cookie-test")
    @ImportAutoConfiguration({ServletWebServerFactoryAutoConfiguration.class, DispatcherServletAutoConfiguration.class,
            WebMvcAutoConfiguration.class, JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class,
            ValidationAutoConfiguration.class})
    @Import({AuthController.class, CurrentUserResolver.class, GlobalExceptionHandler.class, SessionCookie.class,
            IdleProbe.class})
    static class Fixture {
        @Bean
        AuthService authService() {
            return new AuthService(null, null) {
                @Override
                public Optional<UUID> login(String username, String password) {
                    return "learner".equals(username) && "test-password".equals(password)
                            ? Optional.of(USER_ID) : Optional.empty();
                }
            };
        }
    }

    @RestController
    @Profile("auth-cookie-test")
    static class IdleProbe {
        @GetMapping("/test/idle")
        int idleInterval(HttpServletRequest request) {
            var session = request.getSession(false);
            int limit = session.getMaxInactiveInterval();
            if ("true".equals(request.getParameter("shorten"))) {
                session.setMaxInactiveInterval(1);
            }
            return limit;
        }
    }
}
