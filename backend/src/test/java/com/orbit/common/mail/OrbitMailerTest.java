package com.orbit.common.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;

class OrbitMailerTest {

    private final JavaMailSender sender = mock(JavaMailSender.class);

    @Test
    void 계정과_비밀번호가_둘_다_있어야_보내요() {
        new OrbitMailer(sender, "", "", "").sendCode("a@x.com", "제목", "본문", "123456");
        new OrbitMailer(sender, "me@x.com", "", "").sendCode("a@x.com", "제목", "본문", "123456");
        new OrbitMailer(sender, "", "app-password", "").sendCode("a@x.com", "제목", "본문", "123456");
        verify(sender, never()).send(any(SimpleMailMessage.class));

        new OrbitMailer(sender, "me@x.com", "app-password", "").sendCode("a@x.com", "제목", "본문", "123456");
        verify(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    void 보내는_사람은_MAIL_FROM_이_없으면_계정이에요() {
        new OrbitMailer(sender, "me@x.com", "app-password", "").sendCode("a@x.com", "제목", "본문", "123456");
        new OrbitMailer(sender, "me@x.com", "app-password", "orbit@x.com").sendCode("a@x.com", "제목", "본문", "123456");

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender, times(2)).send(sent.capture());
        assertThat(sent.getAllValues()).extracting(SimpleMailMessage::getFrom).containsExactly("me@x.com", "orbit@x.com");
    }

    @Test
    void 보내지_못하면_MAIL_SEND_FAILED() {
        doThrow(new MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        assertThatThrownBy(() -> new OrbitMailer(sender, "me@x.com", "app-password", "")
                .sendCode("a@x.com", "제목", "본문", "123456"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAIL_SEND_FAILED));
    }

    @Test
    void 알림_메일은_보내지_못해도_예외가_없어요() {
        doThrow(new MailSendException("smtp down")).when(sender).send(any(SimpleMailMessage.class));
        new OrbitMailer(sender, "me@x.com", "app-password", "").sendNotice("a@x.com", "제목", "본문");
        verify(sender).send(any(SimpleMailMessage.class));
    }

    @Test
    void 배포에서_메일_설정이_없으면_코드를_남기지_않고_실패해요() {
        assertThatThrownBy(() -> new OrbitMailer(sender, "", "", "", true)
                .sendCode("a@x.com", "제목", "본문", "123456"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.MAIL_SEND_FAILED));
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }

    @Test
    void 배포여도_메일_설정이_있으면_보내요() {
        new OrbitMailer(sender, "me@x.com", "app-password", "", true).sendCode("a@x.com", "제목", "본문", "123456");
        verify(sender).send(any(SimpleMailMessage.class));
    }
}
