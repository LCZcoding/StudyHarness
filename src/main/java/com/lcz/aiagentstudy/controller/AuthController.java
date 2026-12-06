package com.lcz.aiagentstudy.controller;

import com.lcz.aiagentstudy.constant.SessionKeys;
import com.lcz.aiagentstudy.exception.UnauthorizedException;
import com.lcz.aiagentstudy.service.AuthService;
import com.lcz.aiagentstudy.web.CurrentUserResolver;
import com.lcz.aiagentstudy.web.SessionCookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final CurrentUserResolver currentUserResolver;
    private final SessionCookie sessionCookie;

    // 属于dto类 ，只服务 /auth/login 一个入口，所以就近定义，不单独建文件
    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record SessionView(UUID userId, String username) {}

    @PostMapping("/login")
    public ResponseEntity<SessionView> login(@Valid @RequestBody LoginRequest req, HttpServletRequest request) {
        UUID userId = authService.login(req.username(), req.password())
                .orElseThrow(() -> new UnauthorizedException("用户名或密码错误"));
        return ResponseEntity.ok(startSession(request, userId, req.username()));
    }

    @GetMapping("/session")
    public ResponseEntity<SessionView> session(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        try {
            UUID userId = currentUserResolver.requireUserId(request);
            String username = (String) session.getAttribute(SessionKeys.USERNAME);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new SessionView(userId, username));
        } catch (IllegalStateException invalidated) {
            throw new UnauthorizedException("未登录");
        }
    }

    // 登出：204 幂等 —— 登出本就没有失败态，重复调用/未登录调用都不该报错，一律 204 无 body。
    // 收 HttpServletRequest 而不是 HttpSession：不能用参数式 HttpSession，否则未登录的登出请求
    // 也会被 getSession(true) 建出一个空会话，反而"登出"出一个新 Cookie。
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException invalidated) {
                // A concurrent logout already invalidated the session.
            }
        }
        sessionCookie.clear(request, response);
        return ResponseEntity.noContent().build();
    }

    public record RegisterRequest(
            @NotBlank(message = "username 不能为空")
            @Size(min = 2, max = 50, message = "用户名需 2~50 个字符") String username,
            @NotBlank(message = "password 不能为空")
            @Size(min = 6, max = 72, message = "密码需 6~72 个字符") String password) {}

    @PostMapping("/register")
    public ResponseEntity<SessionView> register(@Valid @RequestBody RegisterRequest req, HttpServletRequest request) {
        String username = req.username().trim();
        UUID userId = authService.register(username, req.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(startSession(request, userId, username));
    }

    private SessionView startSession(HttpServletRequest request, UUID userId, String username) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            session = request.getSession(true);
        } else {
            request.changeSessionId();
        }
        session.setAttribute(SessionKeys.USER_ID, userId);
        session.setAttribute(SessionKeys.USERNAME, username);
        return new SessionView(userId, username);
    }
}
