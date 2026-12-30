package com.orbit.common.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

/**
 * 메일 보내기. .env 에 MAIL_USERNAME·MAIL_PASSWORD 가 둘 다 있으면 SMTP(기본 Gmail)로 보내고,
 * 없으면 보내는 대신 서버 로그에 코드를 남겨요 (개발용).
 *
 * <p>배포(orbit.deploy=true, .env 의 ORBIT_DEPLOY=true)에서는 코드를 로그에 남기지 않고 "메일을 보내지 못했어요"로 끝내요.
 * 서버 로그를 볼 수 있는 사람이 남의 비밀번호를 바꿀 수 있어서예요 (검수 M-6)
 */
@Component
public class OrbitMailer {

    private static final Logger log = LoggerFactory.getLogger(OrbitMailer.class);

    private final JavaMailSender sender;
    private final boolean configured;
    private final String from;
    private final boolean deploy;

    public OrbitMailer(JavaMailSender sender, String username, String password, String from) {
        this(sender, username, password, from, false);
    }

    @Autowired
    public OrbitMailer(JavaMailSender sender,
                       @Value("${spring.mail.username:}") String username,
                       @Value("${spring.mail.password:}") String password,
                       @Value("${orbit.mail.from:}") String from,
                       @Value("${orbit.deploy:false}") boolean deploy) {
        this.sender = sender;
        this.deploy = deploy;
        this.configured = !username.isBlank() && !password.isBlank();
        this.from = from.isBlank() ? username.trim() : from.trim();
        if (username.isBlank() != password.isBlank()) {
            log.warn("MAIL_USERNAME 과 MAIL_PASSWORD 중 하나만 있어요. 둘 다 넣어야 메일을 보내요");
        }
        if (deploy && !configured) {
            log.warn("배포 설정인데 메일 설정(MAIL_USERNAME·MAIL_PASSWORD)이 없어요. 인증 코드 메일(가입·비밀번호 찾기)이 모두 실패해요");
        }
    }

    /** 알림 메일. 실패해도 예외를 던지지 않고 로그만 남겨요 */
    public void sendNotice(String to, String subject, String body) {
        if (!configured) {
            if (!deploy) {
                log.warn("[개발용 — 메일 설정 없음] {} 알림: {}", to, subject);
            }
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        try {
            sender.send(message);
        } catch (RuntimeException e) {
            log.warn("알림 메일을 보내지 못했어요: {}", e.getMessage());
        }
    }

    /** code 는 메일 설정이 없을 때 로그에 남길 때만 써요. 보내지 못하면 MAIL_SEND_FAILED */
    public void sendCode(String to, String subject, String body, String code) {
        if (!configured) {
            if (deploy) {
                log.warn("메일 설정이 없어 인증 코드를 보내지 못했어요 (배포에서는 코드를 로그에 남기지 않아요)");
                throw new BusinessException(ErrorCode.MAIL_SEND_FAILED);
            }
            log.warn("[개발용 — 메일 설정 없음] {} 인증 코드: {}", to, code);
            return;
        }
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(body);
        try {
            sender.send(message);
        } catch (MailException e) {
            log.warn("메일을 보내지 못했어요: {}", e.getMessage());
            throw new BusinessException(ErrorCode.MAIL_SEND_FAILED);
        }
    }
}
