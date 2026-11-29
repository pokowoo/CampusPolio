
package com.campuspolio.domain.user.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Getter
@Table(
        name = "users",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_users_email", columnNames = "email"),
                @UniqueConstraint(name = "uk_users_google_id", columnNames = "google_id")
        }
)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class User {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "user_id")
    private Long id;

    @Column(nullable = false, length = 255)
    private String email;

    @Column(name = "google_id", nullable = false, length = 255)
    private String googleId;

    @Column(name = "university_verified", nullable = false)
    private boolean universityVerified;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private UserRole role;

    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;

    private User(String email, String googleId) {
        this.email = email;
        this.googleId = googleId;
        this.universityVerified = false;
        this.role = UserRole.USER;
    }

    public static User createGoogleUser(String email, String googleId) {
        return new User(email, googleId);
    }

    public void verifyUniversity() {
        this.universityVerified = true;
    }

    public void withdraw() {
        this.deletedAt = LocalDateTime.now();
    }

    public void restore() {
        this.deletedAt = null;
    }

    /**
     * 30일이 지난 탈퇴 계정의 기존 식별정보를
     * 별도 테이블에 보관한 후 호출한다.
     *
     * 기존 UNIQUE 제약을 유지하면서
     * 동일 Google 계정의 신규 가입을 허용한다.
     */
    public void replaceIdentityWithWithdrawalPlaceholder() {

        if (!isDeleted()) {
            throw new IllegalStateException(
                    "탈퇴한 사용자만 식별정보를 변경할 수 있습니다."
            );
        }

        if (id == null) {
            throw new IllegalStateException(
                    "저장되지 않은 사용자는 처리할 수 없습니다."
            );
        }

        this.email = "withdrawn+" + id + "@invalid.local";
        this.googleId = "withdrawn:" + id;
    }

    public boolean isActive() {
        return this.deletedAt == null;
    }

    public boolean isDeleted() {
        return this.deletedAt != null;
    }

    @PrePersist
    protected void onCreate() {
        LocalDateTime now = LocalDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = LocalDateTime.now();
    }
}
