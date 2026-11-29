
package com.campuspolio.domain.auth.repository;

import com.campuspolio.domain.auth.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.List;
import java.util.Optional;

public interface RefreshTokenRepository
        extends JpaRepository<RefreshToken, Long> {

    List<RefreshToken> findAllByUser_Id(Long userId);

    Optional<RefreshToken> findByTokenHash(String tokenHash);
}
