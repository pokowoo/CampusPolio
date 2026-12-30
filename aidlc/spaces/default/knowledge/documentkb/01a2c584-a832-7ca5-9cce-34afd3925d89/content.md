# CampusPolio DB 스키마 (main-v2 JPA 엔티티 기준)

> **상태: Flyway `V1__init.sql` 작성의 기준 문서.**
> 이전 운영 DB는 계정 폐쇄와 함께 삭제되어 직접 추출할 수 없다. 그래서 `main-v2`의 JPA 엔티티를 기준(정답)으로 삼는다.
> `ddl-auto: validate`를 유지하므로 새 RDS의 스키마는 엔티티 매핑과 일치해야 앱이 시작한다.
> 원본 자료: 사용자가 정리한 `CampusPolio_운영DB_스키마_정리.md`(2026-12-28, 보관 DDL과 운영 로그를 합친 재구성 초안). 엔티티에 드러나지 않는 인덱스와 FK 삭제 규칙은 그 문서를 참고한다.
> 확인한 코드: `src/main/java/com/campuspolio/domain/*/entity/*.java` 14개와 `global/entity/BaseTimeEntity.java`

## 원칙

- 컬럼 이름, 테이블 이름, 길이, NULL 여부는 엔티티를 따른다. 원본 문서와 다르면 엔티티가 맞다.
- 이름 규칙: Spring Boot 기본(CamelCase를 snake_case로 바꿈). `@Column(name)`이 없는 필드는 snake_case 이름이 된다. 예: `createdAt`은 `created_at`
- `length`가 없는 String은 VARCHAR(255)다.
- 아래 타입은 Hibernate 6의 MySQL 기본 매핑 기준이다(`LocalDateTime`은 DATETIME(6), `boolean`은 BIT(1)/BOOLEAN, `Long`은 BIGINT, `int`/`Integer`는 INT). 실제 V1을 만들 때 아래 "V1 작성 방법"으로 확인한다.
- 엔티티에는 `@OnDelete`가 없다. FK 삭제 규칙(CASCADE, RESTRICT)은 엔티티에 없으므로 V1에서 정한다.

## 원본 문서의 미확정 항목 4개: 엔티티로 확인한 결과

| 항목 | 결과 |
|---|---|
| 1. `project_file.s3_key` 타입 | VARCHAR(255) NOT NULL. `file_url` 컬럼은 엔티티에 없다. 같은 테이블의 `content_type`은 길이 지정이 없어 VARCHAR(255)다(원본 문서는 100). |
| 2. `user_profiles.profile_image` 길이, FK 삭제 규칙 | VARCHAR(1000). FK 삭제 규칙은 엔티티에 없다(V1에서 결정). |
| 3. 인덱스와 FK | 엔티티가 선언한 것은 UNIQUE 제약들과 인덱스 1개(`idx_withdrawn_original_google_id`)뿐이다. 나머지 인덱스는 원본 문서의 보관 DDL 목록을 V1에 넣을지 결정한다. validate는 인덱스를 검사하지 않는다. |
| 4. `refresh_tokens` 제약조건과 타입 | `id` BIGINT IDENTITY, `user_id` BIGINT NOT NULL FK, `token_hash` VARCHAR(255) NOT NULL UNIQUE, `expires_at` NOT NULL, `revoked` NOT NULL, `created_at` NOT NULL. 제약조건 이름은 엔티티에 지정이 없다. |

## 원본 문서와 엔티티가 다른 곳 (추가로 발견)

이 차이를 원본 문서대로 V1에 쓰면 validate가 실패하거나 컬럼이 맞지 않는다.

| 테이블 | 원본 문서 | 엔티티 (기준) |
|---|---|---|
| 포트폴리오-프로젝트 연결 | 테이블 `portfolio_project` | 테이블 **`portfolio_projects`** |
| `portfolio_projects` | `sort_order` | **`display_order`** INT NOT NULL |
| `portfolio_projects` | `created_at`만 있음 | `created_at`, **`updated_at`** 둘 다 NOT NULL (`BaseTimeEntity`) |
| `portfolio` | `thumbnail` VARCHAR(500) | **`thumbnail_url`** VARCHAR(500) |
| `portfolio` | `title` VARCHAR(255) | `title` VARCHAR(**100**) |
| `portfolio` | `slug` VARCHAR(100) | `slug` VARCHAR(**150**) |
| `portfolio` | `description` VARCHAR(1000) | `description` VARCHAR(**500**) |
| `project_file` | `content_type` VARCHAR(100) | `content_type` VARCHAR(**255**) |
| `email_verifications` | `domain_valid` 컬럼 있음 | 엔티티에 **없음**. DB에 남아도 validate는 통과하지만 쓰이지 않는다. |
| `users` | `role` ENUM('ADMIN','USER') | `@Enumerated(STRING)`, `length = 30`, 값은 USER, ADMIN. ENUM과 VARCHAR(30) 중 어느 것으로 둘지 V1에서 확인 |

## 테이블별 컬럼 (엔티티 기준)

### `users` (`User`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| user_id | BIGINT | NO | PK, IDENTITY |
| email | VARCHAR(255) | NO | UK `uk_users_email` |
| google_id | VARCHAR(255) | NO | UK `uk_users_google_id` |
| university_verified | BOOLEAN | NO | |
| role | enum 문자열 (USER, ADMIN) | NO | length 30 |
| deleted_at | DATETIME(6) | YES | soft delete |
| created_at | DATETIME(6) | NO | `@PrePersist` |
| updated_at | DATETIME(6) | NO | `@PrePersist` / `@PreUpdate` |

### `user_profiles` (`UserProfile`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| profile_id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK → users, UK `uk_user_profiles_user_id` (OneToOne) |
| name | VARCHAR(50) | YES | |
| nickname | VARCHAR(50) | NO | |
| bio | VARCHAR(500) | YES | |
| major | VARCHAR(100) | YES | |
| grade | INT | YES | |
| profile_image | VARCHAR(1000) | YES | |
| created_at | DATETIME(6) | NO | |
| updated_at | DATETIME(6) | NO | |

### `email_verifications` (`EmailVerification`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| email_verification_id | BIGINT | NO | PK, IDENTITY |
| email | VARCHAR(255) | NO | 원본 문서의 인덱스 `idx_email_verification_email` 참고 |
| code | VARCHAR(6) | NO | |
| expires_at | DATETIME(6) | NO | |
| verified | BOOLEAN | NO | |
| verified_at | DATETIME(6) | YES | |
| created_at | DATETIME(6) | NO | |

FK 없음.

### `refresh_tokens` (`RefreshToken`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK → users (ManyToOne) |
| token_hash | VARCHAR(255) | NO | UNIQUE (이름 지정 없음) |
| expires_at | DATETIME(6) | NO | |
| revoked | BOOLEAN | NO | |
| created_at | DATETIME(6) | NO | |

### `withdrawn_user_identities` (`WithdrawnUserIdentity`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK `fk_withdrawn_user_identities_user` → users, UK `uk_withdrawn_user_identities_user` |
| original_email | VARCHAR(255) | NO | |
| original_google_id | VARCHAR(255) | NO | INDEX `idx_withdrawn_original_google_id` |
| withdrawn_at | DATETIME(6) | NO | |
| archived_at | DATETIME(6) | NO | |

원본 문서의 실제 DDL 기준: `ON DELETE RESTRICT`, InnoDB, `utf8mb4`, `utf8mb4_unicode_ci`

### `project` (`Project`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| project_id | BIGINT | NO | PK, IDENTITY |
| title | VARCHAR(255) | NO | |
| description | VARCHAR(1000) | YES | |
| thumbnail | VARCHAR(500) | YES | |
| content | MEDIUMTEXT | YES | `@Lob`, `columnDefinition = "MEDIUMTEXT"` |
| status | enum 문자열 (DRAFT, PUBLISHED) | NO | |
| is_public | BOOLEAN | NO | |
| view_count | INT | NO | |
| created_at | DATETIME(6) | NO | |
| updated_at | DATETIME(6) | NO | |
| deleted_at | DATETIME(6) | YES | soft delete |

### `project_external_link` (`ProjectExternalLink`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| ex_id | BIGINT | NO | PK, IDENTITY |
| project_id | BIGINT | NO | FK → project |
| ex_url | VARCHAR(1000) | NO | |
| created_at | DATETIME(6) | YES | 엔티티에 nullable 지정 없음 |

### `project_file` (`ProjectFile`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| file_id | BIGINT | NO | PK, IDENTITY |
| project_id | BIGINT | YES | FK → project (업로드 직후에는 연결 전일 수 있음) |
| original_name | VARCHAR(255) | NO | |
| s3_key | VARCHAR(255) | NO | |
| content_type | VARCHAR(255) | NO | |
| file_size | BIGINT | NO | |
| is_connected | BOOLEAN | NO | |
| uploaded_at | DATETIME(6) | NO | `@PrePersist` |
| deleted_at | DATETIME(6) | YES | soft delete |

### `tag` (`Tag`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| tag_id | BIGINT | NO | PK, IDENTITY |
| tag_name | VARCHAR(10) | NO | UNIQUE (이름 지정 없음) |

### `project_tag` (`ProjectTag`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| project_tag_id | BIGINT | NO | PK, IDENTITY |
| tag_id | BIGINT | NO | FK → tag |
| project_id | BIGINT | NO | FK → project |
| created_at | DATETIME(6) | YES | |

UK `uq_project_tag` (tag_id, project_id)

### `user_project` (`UserProject`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| user_project_id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK → users |
| project_id | BIGINT | NO | FK → project |
| role | enum 문자열 (OWNER, MEMBER) | NO | |
| created_at | DATETIME(6) | NO | |
| updated_at | DATETIME(6) | NO | |

UK `uq_user_project` (user_id, project_id)

### `project_like` (`ProjectLike`)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| like_id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK → users |
| project_id | BIGINT | NO | FK → project |
| created_at | DATETIME(6) | YES | |

UK `uq_project_like` (user_id, project_id)

### `portfolio` (`Portfolio`, `BaseTimeEntity` 상속)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| portfolio_id | BIGINT | NO | PK, IDENTITY |
| user_id | BIGINT | NO | FK → users |
| title | VARCHAR(100) | NO | |
| slug | VARCHAR(150) | NO | UK `uk_portfolio_slug` |
| description | VARCHAR(500) | YES | |
| thumbnail_url | VARCHAR(500) | YES | |
| is_public | BOOLEAN | NO | |
| deleted_at | DATETIME(6) | YES | soft delete |
| created_at | DATETIME(6) | NO | JPA Auditing (`@CreatedDate`) |
| updated_at | DATETIME(6) | NO | JPA Auditing (`@LastModifiedDate`) |

### `portfolio_projects` (`PortfolioProject`, `BaseTimeEntity` 상속)

| 컬럼 | 타입 | NULL | 비고 |
|---|---|---|---|
| portfolio_project_id | BIGINT | NO | PK, IDENTITY |
| portfolio_id | BIGINT | NO | FK → portfolio |
| project_id | BIGINT | NO | FK → project |
| display_order | INT | NO | |
| created_at | DATETIME(6) | NO | JPA Auditing |
| updated_at | DATETIME(6) | NO | JPA Auditing |

UK `uk_portfolio_project` (portfolio_id, project_id)

## 인덱스 (V1에 넣을 후보)

엔티티가 선언한 인덱스는 `idx_withdrawn_original_google_id` 하나다. 아래는 원본 문서의 보관 DDL(2026-11-02) 목록이다. validate와 무관하므로 성능을 위해 V1에 넣을지 결정한다. 테이블 이름은 엔티티 기준으로 고쳤다.

| 인덱스 | 테이블 | 컬럼 |
|---|---|---|
| idx_email_verification_email | email_verifications | email |
| idx_project_public | project | is_public |
| idx_project_status | project | status |
| idx_project_created_at | project | created_at |
| idx_project_view_count | project | view_count |
| idx_portfolio_slug | portfolio | slug (UK와 겹침, 생략 가능) |
| idx_users_deleted_at | users | deleted_at |
| idx_project_deleted_at | project | deleted_at |
| idx_portfolio_deleted_at | portfolio | deleted_at |
| idx_project_file_connected | project_file | is_connected |
| idx_user_project_project | user_project | project_id |
| idx_project_tag_project | project_tag | project_id |
| idx_portfolio_project_portfolio | portfolio_projects | portfolio_id |

## V1__init.sql 작성 방법 (권장)

손으로 DDL을 쓰면 타입 차이로 validate가 실패하기 쉽다. Hibernate가 만든 DDL을 출발점으로 삼는다.

1. 로컬 MySQL(같은 메이저 버전)에 빈 DB를 만든다.
2. 로컬에서만 Hibernate 스키마 생성 스크립트를 켜서(예: `jakarta.persistence.schema-generation.scripts.action=create`) DDL 파일을 뽑는다. 운영 프로필의 `ddl-auto: validate`는 바꾸지 않는다.
3. 뽑은 DDL에 이 문서의 결정 사항(FK 삭제 규칙, 추가 인덱스, 문자셋 `utf8mb4` / `utf8mb4_unicode_ci`)을 더해 `V1__init.sql`로 만든다.
4. 빈 DB에 Flyway로 V1을 적용하고 `ddl-auto: validate`로 앱이 시작하는지 확인한다.

## V1에서 정해야 할 것

- FK 삭제 규칙: 원본 문서의 보관 DDL은 대부분 `ON DELETE CASCADE`, `withdrawn_user_identities`만 `RESTRICT`다. 앱은 주로 soft delete를 쓴다. 보관 DDL을 따를지 정한다.
- `users.role`, `project.status`, `user_project.role`을 MySQL ENUM으로 둘지 VARCHAR로 둘지
- 위 인덱스 목록 중 넣을 것
- `email_verifications.domain_valid`처럼 엔티티에 없는 옛 컬럼은 새 DB에 만들지 않는다(권장).
