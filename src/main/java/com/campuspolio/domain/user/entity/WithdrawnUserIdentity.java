
package com.campuspolio.domain.user.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Getter
@Table(
        name = "withdrawn_user_identities",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_withdrawn_user_identities_user",
                        columnNames = "user_id"
                )
        },
        indexes = {
                @Index(
                        name = "idx_withdrawn_original_google_id",
                        columnList = "original_google_id"
                )
        }
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class WithdrawnUserIdentity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "user_id",
            nullable = false,
            foreignKey = @ForeignKey(
                    name = "fk_withdrawn_user_identities_user"
            )
    )
    private User user;

    @Column(name = "original_email", nullable = false, length = 255)
    private String originalEmail;

    @Column(name = "original_google_id", nullable = false, length = 255)
    private String originalGoogleId;

    @Column(name = "withdrawn_at", nullable = false)
    private LocalDateTime withdrawnAt;

    @Column(name = "archived_at", nullable = false)
    private LocalDateTime archivedAt;

    public static WithdrawnUserIdentity create(User user) {

        if (!user.isDeleted()) {
            throw new IllegalArgumentException(
                    "탈퇴한 사용자만 식별정보를 보관할 수 있습니다."
            );
        }

        WithdrawnUserIdentity identity = new WithdrawnUserIdentity();

        identity.user = user;
        identity.originalEmail = user.getEmail();
        identity.originalGoogleId = user.getGoogleId();
        identity.withdrawnAt = user.getDeletedAt();
        identity.archivedAt = LocalDateTime.now();

        return identity;
    }
}
