package com.lcz.aiagentstudy.web;

import com.lcz.aiagentstudy.constant.SessionKeys;
import jakarta.servlet.SessionCookieConfig;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.UUID;

@Configuration(proxyBeanMethods = false)
public class SessionCookie implements HandlerInterceptor, WebMvcConfigurer {

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this)
                .excludePathPatterns("/auth/login", "/auth/register", "/auth/logout");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (handler instanceof HandlerMethod && request.isRequestedSessionIdValid()) {
            refresh(request, response);
        }
        return true;
    }

    private void refresh(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return;
        }

        Cookie renewed;
        try {
            if (!(session.getAttribute(SessionKeys.USER_ID) instanceof UUID)) {
                return;
            }
            // Tomcat tracks the idle interval on each request. Renew the browser's copy too.
            renewed = cookie(request, request.getRequestedSessionId(), session.getMaxInactiveInterval());
        } catch (IllegalStateException expired) {
            // A concurrent logout can invalidate the session while this request is in flight.
            return;
        }
        response.addCookie(renewed);
    }

    public void clear(HttpServletRequest request, HttpServletResponse response) {
        response.addCookie(cookie(request, "", 0));
    }

    private Cookie cookie(HttpServletRequest request, String value, int maxAge) {
        SessionCookieConfig config = request.getServletContext().getSessionCookieConfig();
        String name = config.getName() == null ? "JSESSIONID" : config.getName();
        Cookie cookie = new Cookie(name, value);
        config.getAttributes().forEach(cookie::setAttribute);

        if (config.getPath() == null) {
            String contextPath = request.getContextPath();
            cookie.setPath(contextPath.isEmpty() ? "/" : contextPath);
        }
        cookie.setHttpOnly(true);
        cookie.setSecure(config.isSecure() || request.isSecure());
        cookie.setMaxAge(maxAge);
        return cookie;
    }
}
