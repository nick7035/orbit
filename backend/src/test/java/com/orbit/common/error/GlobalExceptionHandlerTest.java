package com.orbit.common.error;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

/** 공통 응답 형식·에러 처리가 약속대로 나오는지 확인 (DB 없이 돌아가요) */
class GlobalExceptionHandlerTest {

    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new SampleController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void 성공하면_data에_담긴다() throws Exception {
        mvc.perform(get("/sample/ok"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.name").value("orbit"))
                .andExpect(jsonPath("$.error").isEmpty());
    }

    @Test
    void BusinessException은_ErrorCode의_상태와_코드로_응답한다() throws Exception {
        mvc.perform(get("/sample/duplicated"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.data").isEmpty())
                .andExpect(jsonPath("$.error.code").value("EMAIL_DUPLICATED"))
                .andExpect(jsonPath("$.error.message").value("이미 가입된 이메일이에요"));
    }

    @Test
    void DB에_넣을_수_없는_글자면_400_다른_DB_오류는_500() throws Exception {
        mvc.perform(get("/sample/db").param("state", "22021")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
        mvc.perform(get("/sample/db").param("state", "23505")).andExpect(status().isInternalServerError());
    }

    @Test
    void 주소의_글자가_깨졌으면_400() throws Exception {
        mvc.perform(get("/sample/broken")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"));
    }

    @Test
    void Valid_검사에_실패하면_필드별_이유를_알려준다() throws Exception {
        mvc.perform(post("/sample/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"not-an-email\",\"name\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fields.length()").value(2));
    }

    @Test
    void JSON이_깨지면_INVALID_JSON() throws Exception {
        mvc.perform(post("/sample/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{ 깨진 json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_JSON"));
    }

    @Test
    void 지원하지_않는_요청방식은_405() throws Exception {
        mvc.perform(post("/sample/ok"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.error.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void 예상못한_오류는_500이고_내부_메시지를_숨긴다() throws Exception {
        mvc.perform(get("/sample/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.error.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.error.message").value(ErrorCode.INTERNAL_ERROR.message()));
    }

    @Test
    void Validated_컨트롤러의_파라미터_검사_실패도_INVALID_INPUT() throws Exception {
        mvc.perform(get("/sample/check-email").param("email", "asdfasdfasdqwer"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_INPUT"))
                .andExpect(jsonPath("$.error.fields[0].field").value("email"))
                .andExpect(jsonPath("$.error.fields[0].reason").value("이메일 형식이 아니에요"));
    }

    // ── 테스트용 컨트롤러 (실제 컨트롤러도 이렇게 쓰면 돼요) ──

    record SignupRequest(
            @NotBlank @Email(message = "이메일 형식이 아니에요") String email,
            @NotBlank(message = "이름을 입력해 주세요") String name) {
    }

    record Sample(String name) {
    }

    record EmailParam(@Email(message = "이메일 형식이 아니에요") String email) {
    }

    @RestController
    static class SampleController {

        @GetMapping("/sample/ok")
        ApiResponse<Sample> ok() {
            return ApiResponse.ok(new Sample("orbit"));
        }

        @GetMapping("/sample/db")
        ApiResponse<Void> db(@RequestParam String state) {
            throw new org.springframework.dao.DataIntegrityViolationException("db", new java.sql.SQLException("x", state));
        }

        /** Tomcat 이 % 글자를 못 읽을 때 던지는 예외 */
        @GetMapping("/sample/broken")
        ApiResponse<Void> broken() {
            throw new org.apache.tomcat.util.http.InvalidParameterException("bad");
        }

        @GetMapping("/sample/duplicated")
        ApiResponse<Void> duplicated() {
            throw new BusinessException(ErrorCode.EMAIL_DUPLICATED);
        }

        @PostMapping("/sample/signup")
        ApiResponse<Void> signup(@Valid @RequestBody SignupRequest request) {
            return ApiResponse.ok();
        }

        /** @Validated 컨트롤러에서 Spring 이 던지는 것과 같은 예외를 직접 만들어요 */
        @GetMapping("/sample/check-email")
        ApiResponse<Void> checkEmail(@RequestParam String email) {
            try (var factory = jakarta.validation.Validation.buildDefaultValidatorFactory()) {
                var violations = factory.getValidator().validate(new EmailParam(email));
                if (!violations.isEmpty()) {
                    throw new jakarta.validation.ConstraintViolationException(violations);
                }
            }
            return ApiResponse.ok();
        }

        @GetMapping("/sample/boom")
        ApiResponse<Void> boom() {
            throw new IllegalStateException("DB 비밀번호가 틀림 (화면에 나가면 안 되는 내용)");
        }
    }
}
