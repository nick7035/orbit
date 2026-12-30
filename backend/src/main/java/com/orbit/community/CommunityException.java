package com.orbit.community;

import java.util.List;

import com.orbit.common.error.BusinessException;
import com.orbit.common.error.ErrorCode;
import com.orbit.common.response.ApiResponse.FieldErrorDetail;

/** 어느 칸이 왜 틀렸는지(fields)를 같이 알려 주는 커뮤니티 예외 */
public class CommunityException extends BusinessException {

    private final transient List<FieldErrorDetail> fields;

    public CommunityException(ErrorCode code, List<FieldErrorDetail> fields) {
        super(code);
        this.fields = List.copyOf(fields);
    }

    public List<FieldErrorDetail> getFields() {
        return fields;
    }

    public static CommunityException invalid(String field, String reason) {
        return new CommunityException(ErrorCode.INVALID_INPUT, List.of(new FieldErrorDetail(field, reason)));
    }
}
