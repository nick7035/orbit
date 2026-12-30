package com.orbit.push;

import java.time.Duration;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import com.orbit.common.SlidingWindow;
import com.orbit.common.auth.BearerToken;
import com.orbit.common.auth.UserTokens;
import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse;

@RestController
@RequestMapping("/api/push")
public class PushController {
    private final UserTokens tokens;
    private final PushSubscriptionRepository repo;
    private final PushSender sender;
    private final SlidingWindow limit = new SlidingWindow(Duration.ofMinutes(1));

    PushController(UserTokens tokens, PushSubscriptionRepository repo, PushSender sender) {
        this.tokens = tokens;
        this.repo = repo;
        this.sender = sender;
    }

    record Key(String publicKey) {}
    record Subscription(String endpoint, String p256dh, String auth, String publicKey) {}
    record Saved(long id) {}

    private UserTokens.Session login(String header) {
        return BearerToken.from(header).flatMap(tokens::verify)
                .orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
    }

    private UserTokens.Session lock(String header) {
        var session = login(header);
        if (!limit.tryAcquire(Long.toString(session.userId()), 20)) {
            throw new BusinessException(ErrorCode.PUSH_RATE_LIMITED);
        }
        if (!repo.ready()) throw new BusinessException(ErrorCode.INVALID_INPUT, "지금은 푸시를 쓸 수 없어요");
        if (tokens.lockVersion(session.userId()) != session.version()) throw new BusinessException(ErrorCode.UNAUTHORIZED);
        return session;
    }

    @GetMapping("/key")
    public ApiResponse<Key> key(@RequestHeader(value = "Authorization", required = false) String header) {
        login(header);
        return ApiResponse.ok(new Key(sender.key() != null && repo.ready() ? sender.key() : null));
    }

    @Transactional
    @PutMapping("/subscriptions")
    public ApiResponse<Saved> save(@RequestHeader(value = "Authorization", required = false) String header,
                                   @RequestBody Subscription sub) {
        var session = lock(header);
        if (sender.key() == null || !sender.key().equals(sub.publicKey())) {
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        }
        try {
            PushSender.endpoint(sub.endpoint());
            PushSender.point(sub.p256dh());
            PushSender.decode(sub.auth(), 16);
        } catch (Exception e) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "크롬에서 켜 주세요");
        }
        return ApiResponse.ok(new Saved(repo.save(session, sub, sender.key())));
    }

    @Transactional
    @DeleteMapping("/subscriptions/{id}")
    public ApiResponse<Void> delete(@RequestHeader(value = "Authorization", required = false) String header,
                                    @PathVariable long id) {
        repo.delete(lock(header).userId(), id);
        return ApiResponse.ok();
    }
}
