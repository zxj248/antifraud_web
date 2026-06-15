package org.myitcode.antifraud_web.common;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * 通用状态码枚举
 * 建议根据业务规模规划状态码段：
 * 200: 成功
 * 400-499: 客户端错误 (参数错误、权限不足)
 * 500-599: 服务端错误 (系统异常)
 * 1000-1999: 业务特定错误 (如反诈业务逻辑错误)
 */
@Getter
@AllArgsConstructor
public enum ResultCode {
    SUCCESS(200, "操作成功"),
    FAIL(500, "操作失败"),
    BAD_REQUEST(400, "请求参数错误"),
    UNAUTHORIZED(401, "未授权"),
    FORBIDDEN(403, "禁止访问"),
    NOT_FOUND(404, "资源不存在"),
    INTERNAL_ERROR(500, "系统内部错误");

    private final Integer code;
    private final String message;
}