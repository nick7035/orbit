package com.orbit.phonepass;

import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import com.orbit.auth.SocialLoginController;
import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/phone-pass")
public class PhonePassController {
    private final UserTokens tokens;
    private final PhonePassService service;
    private final SlidingWindow limit = new SlidingWindow(Duration.ofMinutes(1));

    PhonePassController(UserTokens tokens, PhonePassService service) {
        this.tokens = tokens;
        this.service = service;
    }

    record Name(String name) {}

    private UserTokens.Session login(String header) {
        return BearerToken.from(header).flatMap(tokens::verify)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    }

    private UserTokens.Session limited(String header) {
        var session = login(header);
        if (!limit.tryAcquire(Long.toString(session.userId()), 20)) {
            throw new BusinessException(ErrorCode.PUSH_RATE_LIMITED);
        }
        return session;
    }

    /** @CookieValue 는 % 가 섞인 값에서 500 이 나서 원본을 읽어요 */
    private static String cookie(HttpServletRequest http) {
        return SocialLoginController.rawCookie(http, PhonePassService.COOKIE);
    }

    /** 입구(Caddy)가 물어봐요. 로그인 없이, 읽기만 해요 */
    @GetMapping("/check")
    public ResponseEntity<Void> check(HttpServletRequest http) {
        return ResponseEntity.status(service.check(cookie(http)) ? HttpStatus.NO_CONTENT : HttpStatus.FORBIDDEN).build();
    }

    @GetMapping
    public ApiResponse<PhonePassService.Status> status(
            @RequestHeader(value = "Authorization", required = false) String header,
            @RequestHeader(value = PhonePassService.GATE_HEADER, required = false) String gate,
            HttpServletRequest http) {
        return ApiResponse.ok(service.status(login(header).userId(), PhonePassService.gate(gate), cookie(http)));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<Void>> register(
            @RequestHeader(value = "Authorization", required = false) String header,
            @RequestHeader(value = PhonePassService.GATE_HEADER, required = false) String gate,
            @RequestHeader(value = "User-Agent", required = false) String userAgent,
            HttpServletRequest http,
            @RequestBody Name body) {
        var session = limited(header);
        String value = service.register(session, PhonePassService.gate(gate), userAgent, cookie(http), body.name());
        // 저장(commit)이 끝난 뒤에만 쿠키를 줘요. 뒤에 조회를 더 하면 실패했을 때 쿠키를 못 받아요
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, PhonePassService.cookie(value).toString())
                .body(ApiResponse.ok());
    }

    @PostMapping("/seen")
    public ResponseEntity<ApiResponse<PhonePassService.Seen>> seen(
            @RequestHeader(value = "Authorization", required = false) String header,
            @RequestHeader(value = PhonePassService.GATE_HEADER, required = false) String gate,
            HttpServletRequest http) {
        String cookie = cookie(http);
        var touch = service.seen(limited(header).userId(), PhonePassService.gate(gate), cookie);
        var response = ResponseEntity.ok();
        if (touch.extended()) {
            response.header(HttpHeaders.SET_COOKIE, PhonePassService.cookie(cookie).toString());
        }
        return response.body(ApiResponse.ok(touch.seen()));
    }

    @DeleteMapping("/{id}")
    public ApiResponse<Void> delete(@RequestHeader(value = "Authorization", required = false) String header,
                                    @PathVariable long id) {
        service.remove(login(header).userId(), id);
        return ApiResponse.ok();
    }

    @DeleteMapping("/current")
    public ResponseEntity<ApiResponse<Void>> deleteCurrent(
            @RequestHeader(value = "Authorization", required = false) String header,
            HttpServletRequest http) {
        login(header);
        service.removeCurrent(cookie(http));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, PhonePassService.clearedCookie().toString())
                .body(ApiResponse.ok());
    }
}
