
package com.campuspolio.domain.user.repository;

import com.campuspolio.domain.user.entity.WithdrawnUserIdentity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface WithdrawnUserIdentityRepository
        extends JpaRepository<WithdrawnUserIdentity, Long> {

    Optional<WithdrawnUserIdentity> findByUser_Id(Long userId);

    Optional<WithdrawnUserIdentity> findByOriginalGoogleId(
            String originalGoogleId
    );
}
