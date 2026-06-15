package org.myitcode.antifraud_web.exception;

import lombok.Getter;

/**
 * 自定义业务异常
 * 用于在 Service 层抛出，被 Controller 统一捕获并转换为特定的 Result 响应
 */
@Getter
public class BusinessException extends RuntimeException {

    // ======================[ 常用状态码常量 ]=======================
    // 建议将常用的错误码集中管理，避免硬编码
    public static final int BAD_REQUEST = 400;
    public static final int UNAUTHORIZED = 401;
    public static final int FORBIDDEN = 403;
    public static final int NOT_FOUND = 404;
    public static final int INTERNAL_ERROR = 500;

    /**
     * 业务错误码 (对应前端的状态码)
     */
    private final int code;

    // ======================[ 构造方法 ]=======================

    /**
     * 基础构造：传入错误码和消息
     * 示例: throw new BusinessException(400, "参数不能为空");
     */
    public BusinessException(int code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 包装构造：传入错误码、消息和原始异常
     * 作用：保留原始异常的堆栈信息，方便后台排查问题
     * 示例: throw new BusinessException(500, "数据库查询失败", e);
     */
    public BusinessException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    /**
     * 快捷构造：仅传入消息，默认为 500 系统错误
     * 示例: throw new BusinessException("系统繁忙");
     */
    public BusinessException(String message) {
        this(INTERNAL_ERROR, message);
    }
}