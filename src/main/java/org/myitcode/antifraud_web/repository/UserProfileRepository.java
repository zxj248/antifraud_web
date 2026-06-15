package org.myitcode.antifraud_web.repository;

import org.myitcode.antifraud_web.entity.UserEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import java.util.Optional;

/**
 * 用户风险画像数据访问层 - 用于反诈风控
 * 专门根据业务 UserID 查询用户画像数据
 *
 * 注意：虽然操作的是同一张表 (UserEntity)，但为了代码语义分离，
 * 我们保留两个 Repository，一个侧重认证 (username)，一个侧重业务 (userId)。
 */
@Repository
public interface UserProfileRepository extends JpaRepository<UserEntity, Long> {

    /**
     * 根据业务用户ID查找风险画像
     * 对应 UserEntity 中的 userId 字段 (String 类型)
     */
    Optional<UserEntity> findByUserId(String userId);

    /**
     * 检查业务用户ID是否存在
     */
    boolean existsByUserId(String userId);
}