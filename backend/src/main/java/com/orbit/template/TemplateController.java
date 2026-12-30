package com.orbit.template;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.orbit.common.response.ApiResponse;

/** 템플릿 API */
@RestController
@RequestMapping("/api/templates")
public class TemplateController {

    private final TemplateRepository templateRepository;

    public TemplateController(TemplateRepository templateRepository) {
        this.templateRepository = templateRepository;
    }

    /** GET /api/templates → 템플릿 4개 + 각 템플릿의 기본 보드 열 */
    @GetMapping
    public ApiResponse<List<TemplateDto.Template>> list() {
        return ApiResponse.ok(templateRepository.findAll());
    }
}
