package org.myitcode.antifraud_web.service.api;

import org.myitcode.antifraud_web.dto.req.LoginRequest;
import org.myitcode.antifraud_web.dto.req.RegisterRequest;
import org.myitcode.antifraud_web.entity.UserEntity;

import java.util.Map;

/**
 * 认证服务接口
 */
public interface AuthService {

    /**
     * 用户注册
     */
    String register(RegisterRequest request);

    /**
     * 用户登录
     */
    Map<String, String> login(LoginRequest request);

    // ======================[ 新增：配合 UserController 使用的方法 ]=======================

    /**
     * 根据 Token 获取用户名
     * 用于从请求头中提取当前登录用户信息
     */
    String getUsernameFromToken(String token);

    /**
     * 从 Token 中读取业务 userId（JWT claim，与登录接口返回的 userId 一致）
     */
    String getUserIdFromToken(String token);

    /**
     * 根据用户名查询完整的用户实体
     * 用于查询用户画像
     */
    UserEntity findUserByUsername(String username);
}