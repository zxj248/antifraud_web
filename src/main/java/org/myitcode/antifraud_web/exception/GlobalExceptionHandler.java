package org.myitcode.antifraud_web.exception;

import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.myitcode.antifraud_web.common.Result;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity; // 引入 ResponseEntity
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.List;

/**
 * 全局异常处理器
 * 统一拦截业务异常，返回标准 Result 格式
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    /**
     * 拦截自定义的业务异常
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<Result<?>> handleBusinessException(BusinessException e) {
        log.warn("【业务异常】{}", e.getMessage());

        // 构建返回体
        Result<?> result = Result.error(e.getCode(), e.getMessage());

        return ResponseEntity.status(toHttpStatus(e.getCode())).body(result);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Result<?>> handleMethodArgumentNotValid(MethodArgumentNotValidException e) {
        return badRequest(firstValidationMessage(e.getBindingResult().getAllErrors()));
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<Result<?>> handleBindException(BindException e) {
        return badRequest(firstValidationMessage(e.getBindingResult().getAllErrors()));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Result<?>> handleConstraintViolation(ConstraintViolationException e) {
        String message = e.getConstraintViolations().stream()
                .findFirst()
                .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                .orElse("request validation failed");
        return badRequest(message);
    }

    /**
     * 拦截其他未知异常
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Result<?>> handleException(Exception e) {
        log.error("【系统异常】", e);
        Result<?> result = Result.error(500, "系统繁忙，请稍后重试");

        // 修复点：返回 HTTP 500 状态码
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(result);
    }

    private static ResponseEntity<Result<?>> badRequest(String message) {
        return ResponseEntity.badRequest().body(Result.error(BusinessException.BAD_REQUEST, message));
    }

    private static String firstValidationMessage(List<ObjectError> errors) {
        if (errors == null || errors.isEmpty()) {
            return "request validation failed";
        }
        ObjectError error = errors.get(0);
        String message = error.getDefaultMessage() != null ? error.getDefaultMessage() : "request validation failed";
        if (error instanceof FieldError fieldError) {
            return fieldError.getField() + ": " + message;
        }
        return message;
    }

    private static HttpStatus toHttpStatus(int code) {
        return switch (code) {
            case BusinessException.UNAUTHORIZED -> HttpStatus.UNAUTHORIZED;
            case BusinessException.FORBIDDEN -> HttpStatus.FORBIDDEN;
            case BusinessException.NOT_FOUND -> HttpStatus.NOT_FOUND;
            case BusinessException.INTERNAL_ERROR -> HttpStatus.INTERNAL_SERVER_ERROR;
            default -> HttpStatus.BAD_REQUEST;
        };
    }
}
