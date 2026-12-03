package com.tiny.platform.infrastructure.auth.user.repository;

import com.tiny.platform.infrastructure.auth.user.domain.PlatformUserProfile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface PlatformUserProfileRepository extends JpaRepository<PlatformUserProfile, Long> {

    Optional<PlatformUserProfile> findByUserId(Long userId);

    boolean existsByUserId(Long userId);

    boolean existsByUserIdAndStatus(Long userId, String status);

}
