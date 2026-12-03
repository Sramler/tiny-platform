package com.tiny.platform.infrastructure.auth.user.repository;

import com.tiny.platform.infrastructure.auth.user.domain.UserAuthCredential;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * 认证凭证仓库：只负责认证材料读写，不承载作用域策略。
 */
@Repository
public interface UserAuthCredentialRepository extends JpaRepository<UserAuthCredential, Long> {

  List<UserAuthCredential> findByUserId(Long userId);

  Optional<UserAuthCredential> findByUserIdAndAuthenticationProviderAndAuthenticationTypeAndRealmKey(
      Long userId,
      String authenticationProvider,
      String authenticationType, String realmKey);

  @org.springframework.data.jpa.repository.Query("select c from UserAuthCredential c where c.userId=:userId and (c.realmKey='GLOBAL' or c.realmKey=:realmKey) order by c.id")
  List<UserAuthCredential> selectNativeRealmRows(@org.springframework.data.repository.query.Param("userId") Long userId,
      @org.springframework.data.repository.query.Param("realmKey") String realmKey);

  @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
  @org.springframework.data.jpa.repository.Query("select c from UserAuthCredential c where c.id=:id and c.userId=:userId and c.credentialGeneration=:generation")
  Optional<UserAuthCredential> lockOriginal(@org.springframework.data.repository.query.Param("id") Long id,
      @org.springframework.data.repository.query.Param("userId") Long userId,
      @org.springframework.data.repository.query.Param("generation") Long generation);

  boolean existsById(Long id);
}
