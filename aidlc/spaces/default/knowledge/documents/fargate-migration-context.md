# CampusPolio Fargate 전환 컨텍스트

> **상태: 확정한 방향, 아직 만들지 않음 (2026-12-30, 같은 날 운영 방식 개정).**
> 목표 구조의 그림과 표는 `architecture-fargate-target.md`에 있다. 결정의 근거와 세부 내용은 이 문서가 기준이다.
> 이 문서는 `lambda-migration-context.md`(폐기)를 대체한다. 이전 EKS 구조는 `architecture-eks-legacy.md`에 있고 사용하지 않는다.
> "미정"으로 표시한 항목은 아직 결정하지 않은 것이다. 추측으로 채우지 않는다. 도메인 이름은 `<도메인>`으로 적는다.

## 목적

- 배움용 프로젝트이고 트래픽은 매우 적다.

- 요청이 올 때마다 EC2를 켜고 끄는 게 번거로워서 관리형 컨테이너 실행 환경(ECS Fargate)으로 옮긴다.

- 이전 AWS 계정은 비밀값 노출 때문에 폐쇄했고 리소스도 모두 지웠다. 새 계정에서 처음부터 다시 만든다.

- 이번 작업으로 Terraform IaC, 컨테이너 운영, 비동기 처리(SQS, Lambda 워커) 경험을 쌓고 프로젝트 완성도를 높인다.

## 왜 Lambda에서 Fargate로 바꿨나 (2026-12-30)

- 처음 계획은 메인 Spring Boot API를 Lambda(Lambda Web Adapter, Function URL)에서 실행하는 것이었다(`lambda-migration-context.md`).

- 바꾼 이유:
  - 서버 multipart 업로드(최대 100MB)가 Lambda 요청 본문 6MB 제한에 걸린다.
  - Lambda는 동시 실행마다 DB 연결 풀이 생겨 연결 수를 관리하기 어렵다. 얼어 있는 실행 환경이 연결을 붙잡고 있어 Aurora 자동 일시 중지도 불확실해진다.
  - Spring Boot 콜드 스타트가 길다.
  - 지금 Dockerfile과 이미지를 그대로 쓸 수 있다.

- 주의: 진입점으로 API Gateway HTTP API를 고르면서 요청 본문이 다시 10MB로 제한된다. 업로드는 presigned 방식으로 바꾸기로 했으므로(2026-12-30 확정) 첫 번째 이유(100MB 서버 업로드)는 더 이상 성립하지 않는다. 나머지 이유는 그대로다. 게다가 지금 코드에는 multipart 크기 설정이 없어 서버 업로드는 Spring 기본값(파일 1MB)에서 막힌다(아래 "현재 코드").

- Lambda Web Adapter와 Function URL은 쓰지 않는다. Lambda는 AI 리뷰 워커에만 쓴다.

## 운영 방식 비교와 결정 (2026-12-30)

- 비교한 선택지: A. 메인 API를 Lambda로 상시 운영, B. Fargate + ALB 상시 운영, C. Terraform 두 층(기반 층 유지, 실행 층은 개발할 때만 apply) + Fargate 또는 EC2, D. C의 두 층 구조에 진입점(API Gateway 커스텀 도메인)과 DNS를 기반 층으로 옮긴 조합

- 결정: D. 기반 층은 항상 유지하고, 실행 층(NAT 인스턴스, ECS 서비스)은 개발할 때 apply하고 끝나면 destroy한다.

- 고른 이유:
  - 지금은 개발할 때만 사이트가 열려 있으면 되고, 한 달에 약 100시간 켠다. 이 조건에서 D가 가장 싸다(월 약 17달러, 아래 "월 비용 참고"). 같은 조건에서 C의 ALB 방식은 약 20달러, B는 상시 약 52달러다.
  - 진입점과 DNS 레코드가 기반 층에 있어 DNS가 한 번도 바뀌지 않는다. 실행 층을 다시 만들 때 DNS 반영 시간이나 TTL, "없음" 응답 캐시 문제가 없다. 꺼져 있을 때는 API Gateway가 바로 503을 준다.
  - 실행 층을 apply와 destroy로 반복하므로 Terraform만으로 환경을 재현할 수 있는지 매번 확인된다.
  - 나중에 상시 운영으로 바꿀 때 구조를 바꾸지 않고 실행 층을 destroy하지 않으면 된다(월 약 27달러와 기반 비용, Aurora).

- 대안: C의 ALB 방식. 서버 multipart 업로드를 유지하고 싶거나 API Gateway의 30초, 10MB 제한이 문제가 될 때 고른다.

- 다른 선택지를 고르지 않은 이유:
  - A: 상시 운영 비용은 가장 싸지만(Lambda + API Gateway, 월 약 8.5달러와 기반 비용, Aurora), 콜드 스타트와 DB가 깨어나는 시간이 겹치면 30초 제한에 가까워지고, 얼어 있는 실행 환경 때문에 Aurora 일시 중지를 장담할 수 없다. 나중에 상시 비용을 줄이고 싶으면 같은 API Gateway 커스텀 도메인 뒤의 연결 대상만 Lambda로 바꾸는 방법으로 다시 검토할 수 있다.
  - B: 고정 비용이 가장 크다(ALB와 퍼블릭 IPv4가 꺼지지 않는다).
  - C의 EC2 + docker compose: 인스턴스가 직접 공개되어 OS 관리 책임이 생기고, nginx와 Let's Encrypt로 TLS를 끝내면 같은 이름의 인증서를 일주일에 5번까지만 다시 발급받을 수 있어 apply와 destroy를 반복할 수 없다.

- 사이트 공개 범위:
  - 지금: 개발할 때만 연다(월 약 100시간).
  - 나중: 취업 준비를 시작하면 항상 열어야 한다. 그때 실행 층을 계속 둔다.

- 상시 운영으로 바꿀 때 다시 정할 것 (지금은 정하지 않는다):
  - Fargate Spot을 유지할지 온디맨드로 바꿀지(회수되면 새 Task가 뜰 때까지 사이트가 멈춘다)
  - Aurora를 유지할지 RDS로 바꿀지(한 달에 약 200시간보다 오래 깨어 있으면 RDS db.t4g.micro 상시 운영이 더 싸다)
  - 공개 GET API로 들어오는 봇 요청이 DB를 깨우는 비용을 어떻게 다룰지
  - 진입점 뒤의 연결 대상을 Lambda로 바꿀지

## 현재 코드 (기준 브랜치: main-v2)

- Spring Boot 3.5, Java 21, Gradle, JPA, MySQL, Spring Security

- 인증: Google ID Token을 검증한 뒤 JWT를 HttpOnly 쿠키(accessToken, refreshToken, SameSite=None, Secure)로 발급하고 STATELESS로 운영한다. Refresh Token은 MySQL RefreshToken 테이블에 SHA-256 해시로 저장하고 교체(rotation)한다. 인증된 요청마다 `JwtAuthenticationFilter`가 `UserRepository`로 탈퇴 여부를 확인하므로 DB를 조회한다.

- 공개 API: `SecurityConfig`에서 인증 없이 열린 GET API 4개(`/api/home`, `/api/projects`, `/api/projects/*`, `/api/portfolios/*`)는 DB를 조회한다. 진입점 주소로 들어오는 봇이나 스캐너의 요청도 DB를 깨운다.

- Swagger: 운영 프로필에서도 Swagger UI와 `api-docs`가 열려 있다(`SecurityConfig` permitAll, `springdoc.api-docs.enabled: true`). 진입점을 직접 호출할 수 있으므로 API 목록이 그대로 공개된다.

- CSRF: `csrf.disable()`인 상태에서 `SameSite=None` 쿠키로 인증한다. 운영 방식과 관계없이 원래 있던 위험이다. 따로 검토한다.

- Redis: build.gradle에 spring-boot-starter-data-redis와 spring-session-data-redis가 있고 application-prod.yml에 session.store-type: redis가 있다. 확인한 코드에서는 쓰는 곳이 없었다. 이 설정 때문에 지금 코드는 Redis 없이 시작하지 못할 가능성이 높다(확인 필요). RedisTemplate와 HttpSession 사용처를 검색한 뒤 제거한다.

- DB 접속: application-prod.yml의 URL이 `useSSL=false&allowPublicKeyRetrieval=true`라서 DB 연결이 암호화되지 않는다. TLS로 바꾼다.

- 파일: S3에 저장한다. 업로드는 서버가 multipart로 받는다(`ProjectFileValidator.MAX_IMAGE_SIZE` 100MB, REVIEW_SOURCE 코드 파일 1MB). 그러나 저장소에 `spring.servlet.multipart` 크기 설정이 없어 Spring 기본값(파일 1MB, 요청 10MB)이 적용된다. 예전 운영 `.env`에 이 설정이 있었는지는 모른다. 조회는 presigned GET URL(5분)로 한다.

- S3 리전: application-prod.yml에 `cloud.aws.region: ap-northeast-2`로 고정되어 있다.

- 외부 호출: Google 공개키(googleapis.com), Gmail SMTP(smtp.gmail.com:587), Claude API(api.anthropic.com), S3, 앱 시작 시 STS(S3Config.checkAwsIdentity)

- AI 리뷰(ProjectReviewService): 코드 파일 최대 20개(업로드 시 `PROJECT_REVIEW_FILE_LIMIT_EXCEEDED`로 제한), 파일당 2만 자를 프롬프트에 넣고 Claude를 동기로 한 번 호출한다. 체감 처리 시간은 약 20초다(측정값이 아니라 사용 경험).
  - `ClaudeClient.MAX_TOKENS`는 8000이다(3000에서 리뷰 JSON이 잘려 올렸다).
  - Claude 호출·응답 오류는 원인별 오류 코드로 응답한다(PR #17, #19~#23). AI 쪽 문제는 502, 리뷰할 코드가 AI 입력 한도를 넘은 경우(`PROJECT_REVIEW_INPUT_TOO_LARGE`)는 400이다.
  - `ProjectReviewService`에 `@Transactional(readOnly = true)`가 클래스 단위로 붙어 있어 Claude를 기다리는 동안 DB 연결을 잡고 있다.
  - ClaudeConfig의 RestClient에 타임아웃이 없다.

- 설정: ddl-auto: validate, org.hibernate.SQL: debug. Hikari 설정은 없다(기본값: maximum-pool-size 10, minimum-idle은 maximum과 같음, idle-timeout 10분, connection-timeout 30초).

- 헬스 체크와 주기 작업: actuator 의존성이 없고 `@Scheduled`나 `@EnableScheduling`도 없다(2026-12-30 코드 검색). 주기적으로 DB를 깨우는 코드는 없다.

- 이미지: Dockerfile은 `eclipse-temurin:21-jre`에 jar 하나를 복사한다. 이 베이스 이미지는 ARM64 이미지도 제공한다.

- 프론트: Vercel(campus-polio.vercel.app). CORS에 등록되어 있다. 프론트 코드는 별도 저장소 https://github.com/Tim3208/CampusPolio_FE 에 있다. 이 저장소(pokowoo/CampusPolio)의 작성자는 백엔드만 담당했고, 이 저장소는 백엔드만 다룬다.

- 프론트와 백엔드의 연결 구조(프론트 main 브랜치에서 확인): 브라우저는 백엔드를 직접 부르지 않는다. 브라우저는 같은 도메인의 `/api/...`(campus-polio.vercel.app/api/...)로 요청하고, Next.js rewrite(`next.config.ts`)가 환경 변수 `NEXT_PUBLIC_API_BASE_URL`의 백엔드로 넘긴다. 서버 렌더링(SSR) 요청은 그 주소로 직접 가며 `accessToken` 쿠키를 헤더에 실어 보낸다. 요청에는 `credentials: "include"`가 켜져 있다.

- 쿠키 도메인: 백엔드(AuthController, UserController)는 쿠키에 `Domain` 속성을 지정하지 않는다. 브라우저가 보는 응답 주소가 vercel.app이므로 쿠키는 campus-polio.vercel.app의 퍼스트파티 쿠키로 저장된다. 백엔드를 고정 주소로 바꿔도 브라우저는 Vercel rewrite를 거치므로 쿠키 구조는 바뀌지 않는다.

- 프론트 업로드: `src/entities/project/api/request-project-file-upload.ts`가 `FormData`(multipart)로 `/api/projects/{id}/files?purpose=...`에 보낸다. 100MB 업로드를 위해 `proxyClientMaxBodySize: "110mb"`를 설정했다.

- 프론트 Google 로그인: Google Identity Services로 받은 idToken을 `POST /api/auth/login`에 `{ idToken }`으로 보낸다(`NEXT_PUBLIC_GOOGLE_CLIENT_ID`).

- 기존 배포: GitHub Actions로 Docker Hub에 push한 뒤 EC2에 SSH로 접속해 docker compose(backend, redis, nginx)를 실행한다(`deploy.yml`, `EC2_SSH_KEY`). 별도로 OIDC로 ECR에 push하는 실험용 워크플로(`build-and-push-ecr.yml`, `deploy-eks-backend.yml`)가 있다. 세 워크플로 모두 폐쇄한 계정(034317881539)의 역할이나 SSH 키를 쓰므로 새로 작성한다. SSH 배포는 접근 원칙(키 페어 없음)에 맞지 않는다.

- 보안: master 브랜치 기록에 예전 DB 접속 정보가 남아 있다. 그 계정은 폐쇄했다. 새 환경에서는 비밀값을 절대 코드나 git에 두지 않는다.

## 확정한 방향

- 작업 순서: 한 번에 많이 바꾸지 않는다. Terraform 기반 층을 먼저 만들고, Flyway를 로컬에서 검증하고, 코드를 정리한 뒤, 진입점과 DNS를 만들고, Fargate에 올린다. 처음 계획은 현재 코드를 그대로 올려 인프라를 검증하는 것이었지만, Redis 세션 설정 때문에 지금 코드가 Redis 없이 시작하지 못할 가능성이 높아 코드 정리를 첫 배포 앞으로 옮겼다. 순서는 아래 "AI-DLC 진행 계획"을 따른다.

- IaC 우선: 목표가 IaC 학습이므로 Terraform으로 할 수 있는 것은 Terraform으로 만든다(Budgets 포함). 사람의 AWS 접근(IAM Identity Center, IAM 사용자)은 Terraform으로 만들지 않는다(아래 "AWS 계정 유형" 참고).

- Terraform 작성 기준 (2026-12-30 확정, 근거: HashiCorp Style Guide, AWS Prescriptive Guidance "Terraform AWS Provider best practices"):
  - 구조: 기능 단위 모듈로 나누고, 루트 모듈이 모듈을 연결한다. 출력은 리소스 속성에서 만든다. `depends_on`은 숨은 의존성에만 주석과 함께 쓴다.
  - 모듈은 모두 직접 작성한다(학습 목표). 공개 모듈(`terraform-aws-modules` 등)은 쓰지 않는다.
  - 버전 고정: `required_version`은 1.11 이상(write-only 인수 때문), AWS provider는 `~>`로 메이저 버전을 고정한다. `.terraform.lock.hcl`은 커밋하고, 로컬(Windows)과 CI(Linux) 해시를 모두 담는다(`terraform providers lock -platform=windows_amd64 -platform=linux_amd64`).
  - 파일 구성: 모듈마다 `main.tf`, `variables.tf`, `outputs.tf`, `versions.tf`, README. provider와 backend는 루트 모듈에만 둔다.
  - 변수: 모든 변수에 type과 description, 필요하면 validation. 민감한 값은 `sensitive = true`. 환경마다 다른 값은 `*.tfvars`로 넣고, `*.tfvars`는 커밋하지 않으며 `*.tfvars.example`만 커밋한다.
  - 태그: provider `default_tags`에 Project, Environment, ManagedBy, Layer(foundation, runtime)를 넣고, 리소스에는 Name만 붙인다.
  - 이름과 반복: snake_case, 리소스 이름에 리소스 타입을 반복하지 않는다. 이름 있는 여러 리소스는 `count` 대신 `for_each`.
  - 하드코딩 금지: 계정 ID, ARN, AMI ID는 data source(`aws_caller_identity`, `aws_ami` 등)로 읽는다. IAM 정책은 `aws_iam_policy_document`로 쓴다.
  - 보안 기본값: S3, Aurora, state 버킷 암호화, S3 퍼블릭 접근 차단, 최소 권한 IAM, 보안 그룹은 필요한 출처만
  - 검사: `terraform fmt -check`, `terraform validate`, TFLint(AWS 규칙 플러그인), Trivy 설정 검사(`trivy config`, 예전 tfsec이 Trivy에 합쳐졌다). intent 1부터 로컬에서 돌리고, intent 9부터 CI(PR)에서도 돌린다.
  - plan과 apply: plan 결과는 PR에 남기고, apply와 destroy는 사람이 plan을 확인한 뒤 직접 실행한다.

- AWS 계정 유형 (2026-12-29 확정):
  - 새로운 AWS 경험(소셜 로그인, 프로젝트 단위, 무료 크레딧 100달러)의 프로젝트를 쓴다. 계정 930848659732, 리전 `ap-southeast-2`.
  - 사람의 접근 권한은 AWS가 관리한다(관리형 IAM, SCP/RCP). 작성자 혼자 쓰므로 IAM Identity Center나 팀 멤버 설정은 하지 않는다.
  - 로컬 인증은 `aws login --profile campuspolio`로 받는 임시 자격 증명을 쓴다(12시간 유효, 90일까지 브라우저 없이 갱신). 로컬 Terraform도 이 프로필로 실행한다. 확인한 역할은 `AccountFullAccessRole`이다.
  - 사용자 확인 기준: 계획한 서비스 모두 무료 플랜에서 쓸 수 있다. 서비스가 동작하지 않으면 `aws freetier get-account-plan-state`와 지원 서비스 목록을 확인한다.
  - 모든 리전 리소스는 `ap-southeast-2`에만 만든다(다른 리전 불가).
  - 지출 한도와 청구는 AWS Settings에서, Budgets는 Billing and Cost Management에서 관리한다.

- 리전: `ap-southeast-2`(시드니). 새로운 AWS 경험 프로젝트는 연락처 주소로 리전이 정해지고 다른 리전에 리소스를 만들 수 없다(2026-12-30 재확인). 레거시는 서울(`ap-northeast-2`)이었다. Vercel → API Gateway → Fargate → Aurora 왕복이 서울보다 길어지는 지연 시간은 배움용이라 감수한다. Vercel 함수 리전도 가까운 곳으로 맞출 수 있는지 나중에 확인한다.

- Terraform으로 할 수 없어 콘솔에서 하는 것 (최소한만):
  - 프로젝트(계정) 생성
  - `aws login`으로 로컬 자격 증명 받기
  - 가비아 DNS 관리에서 `api.<도메인>`을 Route 53 호스팅 영역의 네임서버 4개로 위임하는 NS 레코드 입력(한 번만)

- Terraform 비밀값 처리: Terraform 상태 파일에는 리소스 값이 평문으로 남으므로 비밀값을 상태에 넣지 않는다.
  - Aurora 마스터 비밀번호와 SSM 파라미터 값은 상태에 저장되지 않는 write-only 인수를 쓴다(`aws_rds_cluster`의 write-only 마스터 비밀번호 인수, `aws_ssm_parameter`의 `value_wo`). Terraform 1.11 이상과 이를 지원하는 AWS provider 버전이 필요하므로 적용할 때 확인한다.
  - write-only 인수를 쓸 수 없으면 SSM 파라미터를 자리표시 값으로 만들고 `lifecycle { ignore_changes = [value] }`를 둔 뒤 실제 값은 콘솔이나 CLI로 넣는다.
  - `manage_master_user_password`(Secrets Manager)는 비밀 하나마다 월 요금이 있어 비용 원칙에 따라 쓰지 않는다.
  - 워커 Lambda의 `CLAUDE_API_KEY`도 Terraform 환경 변수로 넣지 않는다(상태 파일에 남는다). 워커가 시작할 때 SSM에서 읽는다.

- Terraform 두 층 (운영 방식 D):
  - 기반 층(`live/foundation`, 항상 유지): bootstrap에서 만든 state 버킷을 쓴다. Budgets, VPC와 서브넷, S3·DynamoDB 게이트웨이 엔드포인트, 파일 S3 버킷, ECR, SSM 파라미터, Aurora, AI 리뷰 워커(SQS, DLQ, DynamoDB, 워커 Lambda), Route 53 위임 호스팅 영역, ACM 인증서, API Gateway HTTP API와 커스텀 도메인, `api.<도메인>` DNS 레코드, VPC Link, Cloud Map 네임스페이스와 서비스, ECS 클러스터, Task Definition, IAM 역할, CloudWatch 로그 그룹
  - 실행 층(`live/runtime`, 개발할 때만 apply하고 끝나면 destroy): NAT 인스턴스(와 그 퍼블릭 IPv4), ECS 서비스
  - 실행 층에는 지워져도 되는 것만 둔다. 데이터, 로그, 인증서, DNS는 모두 기반 층에 있다. 무료이거나 거의 무료인 리소스(ECS 클러스터, Task Definition, IAM 역할, 로그 그룹)는 기반 층에 둔다.
  - 두 층은 루트 모듈과 state 키를 따로 둔다. 실행 층이 기반 층 값을 읽는 방법(data source 또는 원격 state)은 intent 1에서 정한다.
  - 기반 층을 실수로 destroy하지 않게 한다: Aurora와 S3 버킷, Route 53 호스팅 영역에 `prevent_destroy`를 둔다. 호스팅 영역을 다시 만들면 네임서버 값이 바뀌어 가비아 위임을 다시 해야 한다.
  - 실행 층을 다시 apply할 때 ECS 서비스는 Task Definition 패밀리의 최신 ACTIVE 리비전을 읽어 쓴다. Terraform이 처음 만든 리비전을 쓰면 CI/CD가 올린 최신 이미지가 아니라 예전 이미지로 되돌아간다.

- 실행 방식 (메인 API): ECS Fargate 서비스. 지금 Dockerfile의 이미지를 ECR에 올려 그대로 쓴다.
  - Task 크기: ARM64(Graviton), 0.5 vCPU, 메모리 1GB. 이미지는 arm64와 amd64를 함께 담은 멀티 아키텍처 이미지로 빌드한다(아래 "컨테이너 이미지").
  - 용량: Fargate Spot. Task가 하나라서 Spot이 회수되면 새 Task가 뜰 때까지 서비스가 멈춘다. 개발할 때만 쓰므로 감수한다(상시 운영으로 바꿀 때 다시 정한다). 회수 전에 2분 경고(SIGTERM)가 오므로 Spring Boot graceful shutdown을 켠다. Spot 가격은 적용할 때 확인한다.
  - Task 수: 실행 층이 있는 동안 1개. 실행 층을 destroy하면 ECS 서비스가 없어진다. 이전 결정("데모가 없을 때 desired count 0")은 실행 층 destroy로 바꿨다.
  - 배치: 프라이빗 서브넷, 퍼블릭 IP 없음. 나가는 트래픽은 NAT 인스턴스를 거친다.

- 진입점: API Gateway HTTP API + 리전 커스텀 도메인 `api.<도메인>` + VPC Link(V2). 로드 밸런서는 두지 않는다. 모두 기반 층에 둔다.
  - 고른 이유: 고정 비용이 거의 없다(요청 100만 건당 1.29달러). ALB는 시간 요금(월 약 18.4달러)과 퍼블릭 IPv4 요금(서브넷 2개면 월 약 7.3달러)이 있다.
  - 인증서: ACM 공개 인증서(`ap-southeast-2`, 리전 커스텀 도메인용). DNS 검증 레코드는 Route 53 위임 영역에 Terraform으로 만든다.
  - 연결 방식: VPC Link가 AWS Cloud Map 서비스 디스커버리로 Task를 찾는다. ECS 서비스는 Cloud Map에 SRV 레코드로 등록해야 한다(AWS 문서 "Create private integrations for HTTP APIs in API Gateway"). Cloud Map 요금은 리소스당 월 0.10달러와 API 호출 100만 건당 1달러다. DNS 네임스페이스는 Route 53 프라이빗 호스팅 영역을 만들므로 그 요금이 더 붙는지 적용할 때 확인한다.
  - 꺼져 있을 때: 실행 층이 없으면 Cloud Map에 등록된 Task가 없어 API Gateway가 503을 준다. 프론트는 이 응답에 "서버가 꺼져 있다" 안내를 보여 줄 수 있다.
  - 제한(늘릴 수 없음): 요청 본문 10MB, 통합 제한 시간 30초(AWS 문서 "Quotas for configuring and running an HTTP API").
    - 10MB 제한 때문에 presigned 업로드가 필수다(아래 "Fargate로 바꾸면서 고칠 코드" 1번).
    - 30초 제한 때문에 AI 리뷰를 비동기로 바꾼다. 동기 리뷰(약 20초)에 멈춘 DB가 깨어나는 시간(약 15초)이 더해지면 30초를 넘을 수 있다.
  - 주소: Vercel의 `NEXT_PUBLIC_API_BASE_URL`은 `https://api.<도메인>`으로 한 번만 설정한다. 실행 층을 다시 만들어도 바꾸지 않는다.
  - 직접 호출: `api.<도메인>`은 Vercel을 거치지 않고도 호출할 수 있다. 막지 않고 열어 둔다(2026-12-30 확정). 앱 인증(JWT 쿠키)만으로 보호하며, 이전 EC2 운영과 같은 수준이다. Vercel은 고정 출발 IP가 없어 IP로는 막을 수 없다.

- DNS: `api` 서브도메인만 Route 53에 위임한다(2026-12-30 확정).
  - Route 53에 `api.<도메인>` 공개 호스팅 영역을 만든다(월 0.50달러, 공식 요금 페이지 기준, 추정). 나머지 레코드는 가비아 DNS에 그대로 둔다.
  - 가비아 DNS 관리에서 `api` 이름으로 NS 레코드 4개(Route 53 영역의 네임서버)를 넣는다. 가비아가 서브도메인 NS 레코드를 지원하는지는 intent 5에서 확인한다.
  - `api.<도메인>` 레코드는 API Gateway 커스텀 도메인을 가리키는 별칭 레코드이며 기반 층에 있으므로 바뀌지 않는다.

- AI 리뷰: 비동기로 분리한다(이전 계획의 "MSA 후보"가 아니라 계획 안의 단계).
  - 흐름: 메인 API가 리뷰 작업을 만들어 DynamoDB에 대기 상태로 저장하고 SQS에 넣은 뒤 202와 reviewId를 응답한다. 워커 Lambda가 SQS 메시지를 받아 S3에서 코드를 읽고 Claude를 호출한 뒤 결과를 DynamoDB에 저장한다. 프론트는 조회 API로 결과를 폴링한다.
  - 워커: 일반 Java 21 핸들러(Spring wrapper 없음). VPC 밖에 두므로 Claude, S3, DynamoDB, SSM에 NAT 없이 접근한다. 워커는 기반 층에 있지만, 리뷰 요청은 메인 API가 만들므로 실행 층이 없으면 새 작업이 생기지 않는다.
  - 워커는 Aurora에 접근할 수 없다(Aurora는 프라이빗 서브넷). 그래서 워커에 필요한 정보(reviewId, 코드 파일의 S3 키와 원래 파일 이름)는 메인 API가 SQS 메시지에 모두 담는다. 권한 확인과 파일 목록 조회는 메인 API가 작업을 만들 때 끝낸다.
  - 결과 저장: DynamoDB 테이블, 키는 reviewId. 리뷰 결과를 RDB 데이터와 조인할 계획은 없으므로 RDB에 두지 않는다. 항목에 userId와 projectId를 함께 저장하고, 조회 API는 요청한 사용자가 그 리뷰의 주인인지(또는 프로젝트 OWNER·MEMBER인지) 확인한다. 이 확인이 없으면 reviewId만 알면 남의 결과를 볼 수 있다.
  - 중복 처리: SQS는 같은 메시지를 두 번 보낼 수 있다(최소 한 번 전달). 워커는 DynamoDB 조건부 갱신으로 대기 상태일 때만 처리 중으로 바꿔 Claude를 두 번 부르지 않게 한다.
  - 실패 처리: 실패한 메시지는 DLQ로 보낸다. 재시도할 때마다 Claude 비용이 나가므로 최대 수신 횟수는 작게 둔다(값은 intent 7에서 정한다). SQS 가시성 제한 시간은 워커 제한 시간보다 길게 둔다.
  - 오류 코드: 지금의 `PROJECT_REVIEW_*` 오류(동기 응답)는 리뷰 결과의 실패 사유로 옮겨 간다. 프론트에 보낸 오류 코드 안내는 비동기 전환 때 다시 보내야 한다.
  - Bedrock: Claude API 대신 Amazon Bedrock(Converse API)을 쓰면 `CLAUDE_API_KEY`가 필요 없다. 시드니 리전 모델 지원을 확인한 뒤 intent 7에서 함께 검토한다. 워크숍 예제의 Lambda MicroVM은 리뷰가 코드를 읽기만 하므로 쓰지 않는다.

- DB: Aurora MySQL Serverless v2. MySQL 호환이라 JPA, Flyway, 쿼리는 그대로다. DynamoDB로 바꾸지 않는다(관계형 데이터).
  - 자동 일시 중지: 최소 용량 0 ACU. 연결이 하나도 없는 상태가 정해진 시간 동안 이어지면 멈추고, 멈춘 동안에는 컴퓨팅 요금이 없다(스토리지 요금은 나간다).
  - 최대 용량 2 ACU, 일시 중지까지의 대기 시간 300초(설정할 수 있는 최솟값)(2026-12-30 확정). 깨어 있을 때 비용은 시간당 최대 0.40달러다.
  - 클러스터 파라미터 그룹:
    - `wait_timeout`을 짧게 둔다(예: 300초, 기본값은 8시간). 앱이 유휴 연결을 놓쳐도 서버가 끊으므로 일시 중지가 늦어지는 시간에 상한이 생긴다.
    - `require_secure_transport`를 켜서 TLS 연결만 받는다. 앱의 `useSSL=false`는 TLS 접속으로 바꾼다.
  - 스토리지 구성: I/O 사용량이 적으므로 Standard. ACU 요금이 I/O-Optimized(ACU 시간당 0.26달러)보다 싸다(0.20달러).
  - 인스턴스: Serverless v2 writer 하나. 읽기 전용 인스턴스는 두지 않는다.
  - 네트워크: VPC 안 프라이빗 서브넷, 공개하지 않는다. 보안 그룹은 Fargate Task와 NAT 인스턴스(포트 포워딩)에서 오는 3306만 허용한다.
  - 엔진 버전: Aurora MySQL 3(MySQL 8.0 호환) 중 0 ACU 자동 일시 중지를 지원하는 버전. 정확한 버전은 적용할 때 확인한다. Flyway 로컬 검증(intent 3)은 MySQL 8.0으로 한다.
  - RDS Proxy는 쓰지 않는다. RDS Proxy는 DB 인스턴스에 연결을 계속 열어 두므로 자동 일시 중지를 막는다.
  - binlog 복제를 켜지 않는다. 켜면 writer가 자동으로 멈추지 않는다.

- 자동 일시 중지를 깨는 것 (근거: AWS 문서 "Scaling to Zero ACUs with automatic pause and resume for Aurora serverless", AWS Database Blog "Introducing scaling to 0 capacity with Amazon Aurora Serverless v2"):
  - 사용자 연결이 하나라도 열려 있으면 멈추지 않는다. SQL을 실행하지 않는 유휴 연결도 해당한다.
  - Hikari 기본값은 minimum-idle이 maximum-pool-size와 같아 Task가 떠 있는 동안 연결을 계속 열어 둔다. `minimum-idle: 0`으로 두고 `idle-timeout`이 지나면 유휴 연결이 모두 닫히게 한다. Hikari `keepalive-time`은 켜지 않는다(유휴 연결을 주기적으로 사용한다).
  - 마지막 요청 뒤 DB가 멈추기까지 걸리는 시간은 Hikari `idle-timeout`과 Aurora 대기 시간(300초)을 더한 값이다. 기본 idle-timeout(10분)이면 약 15분이다.
  - 헬스 체크가 DB 상태를 확인하면 주기적으로 DB를 깨운다. 헬스 체크 경로는 인증 없이 열려 있고 DB를 건드리지 않아야 한다. actuator를 넣는다면 DB 헬스 지표를 끈다.
  - 공개 GET API 4개는 DB를 조회한다. 실행 층이 떠 있는 동안 진입점으로 들어오는 봇이나 스캐너의 요청도 DB를 깨운다. 지금은 개발할 때만 켜므로 영향이 작다. 상시 운영으로 바꿀 때 다시 본다. WAF로 막으면 웹 ACL 하나에 월 5달러부터(추정) 들어 비용 원칙과 맞지 않는다.
  - 스케줄러나 주기 작업: 지금은 없다(2026-12-30 확인). 새로 만들 때 DB를 조회하는지 확인한다.
  - SSM 포트 포워딩으로 DB에 접속하면 DB가 깨어난다. 접속을 끝낼 때 클라이언트 연결을 닫는다.
  - 실행 층을 destroy하면 Task가 없어 연결이 원천적으로 사라지므로 DB가 확실히 멈춘다.

- 깨어나는 시간: 멈춘 DB는 보통 약 15초 뒤 연결을 받는다. 24시간 넘게 멈춰 있었다면 더 오래 걸릴 수 있다(AWS 문서). 이 시간보다 길어야 하는 것:
  - Hikari `connection-timeout`(기본 30초)
  - 앱 시작: Flyway와 `ddl-auto: validate`가 시작할 때 DB에 연결하므로 Task가 시작할 때마다 DB가 깨어난다. 컨테이너 헬스 체크의 시작 유예 시간(`startPeriod`)을 넉넉히 둔다.
  - 프론트 쪽 제한 시간: 사용자 요청은 API Gateway 30초 제한을 받는다. DB가 오래 멈춰 있었다면 첫 요청이 실패할 수 있다. 실행 층을 apply하면 Task 시작 때 DB가 먼저 깨어나므로 보통은 사용자 요청보다 앞선다.
  - AWS 문서는 깨어난 직후의 일시적인 연결 오류는 재시도하라고 권장한다.

- Hikari 설정 (Aurora 일시 중지 기준, intent 4에서 측정한 뒤 확정한다):
  - `minimum-idle: 0`
  - `idle-timeout`: 짧게(예: 60초). Hikari 최솟값은 10초다.
  - `maximum-pool-size`: Task 1개(배포 중에는 잠시 2개)와 Aurora 최대 2 ACU 기준으로 작게(예: 5). 이전 계획의 "풀 2, 예약 동시성 5"는 Lambda 동시 실행 때문에 정한 값이라 버린다.
  - `connection-timeout`: 깨어나는 시간보다 길게(기본 30초 유지 검토)

- 네트워크: VPC, 서브넷은 퍼블릭과 프라이빗(기반 층). Fargate Task와 Aurora는 프라이빗 서브넷에 둔다.
  - NAT 인스턴스(t4g.nano, fck-nat) 하나를 퍼블릭 서브넷에 둔다(실행 층). NAT Gateway는 비용 때문에 쓰지 않는다. 실행 층이 없으면 프라이빗 서브넷에서 인터넷으로 나가는 경로가 없지만, 그때는 나갈 Task도 없다.
  - 프라이빗 서브넷의 기본 경로(0.0.0.0/0 → NAT 인스턴스)는 실행 층에서 NAT 인스턴스와 함께 만들고 지운다. 라우팅 테이블 자체는 기반 층에 둔다.
  - Fargate Task가 NAT를 거쳐 접근하는 것: Google 공개키, Gmail SMTP, ECR API, CloudWatch Logs, SSM(비밀값), SQS. 이전 문서의 "이미지 Pull에는 NAT 비용이 들지 않는다"는 Lambda에만 맞는 말이었다. Fargate Task는 자기 서브넷 경로로 ECR, CloudWatch Logs, SSM에 접근한다.
  - 게이트웨이 VPC 엔드포인트(무료): S3, DynamoDB. ECR 이미지 레이어는 S3에서 받으므로 S3 게이트웨이 엔드포인트로 간다.
  - SQS에는 게이트웨이 엔드포인트가 없다. 인터페이스 엔드포인트는 비용 원칙에 따라 쓰지 않으므로 메인 API가 SQS에 보내는 메시지는 NAT를 거친다.
  - NAT 인스턴스가 멈추면 Task 시작(이미지 Pull, 비밀값 조회), 로그인, 메일, 리뷰 요청 접수(SQS)가 실패한다. 배움용이라 감수한다.

- 비밀값: SSM Parameter Store SecureString(DB 비밀번호, JWT_SECRET, CLAUDE_API_KEY, MAIL_PASSWORD 등)
  - 메인 API: Task Definition의 `secrets` 필드로 SSM 파라미터를 환경 변수로 주입한다. 이것으로 이전 계획의 미정 항목(비밀값 전달 방식)이 정해졌다.
  - Task 실행 역할(Execution Role)에 해당 파라미터의 `ssm:GetParameters` 권한을 준다. 기본 키(`aws/ssm`)가 아닌 KMS 키를 쓰면 `kms:Decrypt`도 필요하다.
  - 비밀값은 Task가 시작할 때 Task의 네트워크 경로(NAT)로 받아 온다.
  - 워커 Lambda: 시작할 때 SSM에서 `CLAUDE_API_KEY`를 읽는다(VPC 밖이라 NAT가 필요 없다).

- IAM 역할 (최소 권한, 리소스 ARN을 좁힌다):
  - Task 실행 역할: ECR Pull, CloudWatch Logs 쓰기, SSM 파라미터 읽기
  - Task 역할(앱): S3 버킷 읽기·쓰기, SQS 리뷰 큐 보내기, DynamoDB 리뷰 테이블 쓰기·읽기
  - 워커 역할: S3 리뷰 코드 읽기, DynamoDB 리뷰 테이블 갱신, SSM `CLAUDE_API_KEY` 읽기, SQS 이벤트 소스 소비, CloudWatch Logs 쓰기

- Terraform: 상태는 S3 백엔드에 use_lockfile = true로 저장한다. 상태 버킷은 bootstrap 폴더에서 따로 만들고 버전 관리, 서버 측 암호화, 퍼블릭 접근 차단을 켠다.
  - 루트 모듈: `live/foundation`(기반 층), `live/runtime`(실행 층). state 키를 따로 둔다.
  - 기능 단위 모듈(예상): `network`, `nat-instance`, `database`, `storage`, `dns-cert`, `api-entry`, `ecs-service`, `review-worker`. 최종 배치는 각 intent에서 정한다.
  - database 모듈은 RDS 인스턴스가 아니라 Aurora 클러스터(`aws_rds_cluster`), Serverless v2 인스턴스(`aws_rds_cluster_instance`, 인스턴스 클래스 `db.serverless`), 스케일링 설정(최소 0, 최대 2, 대기 300초), 클러스터 파라미터 그룹, 서브넷 그룹(가용 영역 2개)으로 바뀐다.
  - 기반 층은 한 번에 모두 적용하지 않고 intent마다 필요한 모듈을 하나씩 apply하고 확인한다(예: network 후 실행 층 NAT를 apply해 Session Manager 접속 확인, database 후 포트 포워딩으로 Aurora 접속 확인).
  - CI/CD가 올린 Task Definition 리비전을 Terraform이 되돌리지 않게 한다(위 "Terraform 두 층"의 최신 리비전 읽기, 필요하면 `lifecycle { ignore_changes = [...] }`). 이전 계획의 Lambda `image_uri` 무시와 같은 원칙이다.
  - *.tfstate와 *.tfvars는 git에 올리지 않는다. terraform apply와 destroy는 사람이 plan을 확인한 뒤 직접 실행한다.

- 스키마: Flyway를 도입한다(flyway-core, flyway-mysql). 현재 스키마 전체를 V1__init.sql로 만들고 ddl-auto: validate는 유지한다. 빈 Aurora에서는 validate 때문에 앱이 시작하지 못하므로 Flyway가 꼭 필요하다.

- 새 계정에서 가장 먼저 AWS Budgets 알람을 만든다. 실행 층을 destroy하는 것을 잊었을 때도 이 알람으로 알아챈다.

- 접근 방식 (액세스 키 없음):
  - EC2(NAT 인스턴스) 접속은 SSM Session Manager만 쓴다. SSH 키 페어를 만들지 않고 보안 그룹에 22번 인바운드를 두지 않는다.
  - NAT 인스턴스에 `AmazonSSMManagedInstanceCore` 정책이 붙은 인스턴스 프로파일을 연결한다. NAT 인스턴스는 퍼블릭 서브넷에서 인터넷으로 SSM에 연결하므로 SSM용 인터페이스 VPC 엔드포인트는 만들지 않는다.
  - fck-nat AMI(Amazon Linux 2023 기반)에 SSM 에이전트가 들어 있는지 적용할 때 확인한다.
  - IAM 액세스 키(장기 자격 증명)는 만들지 않는다. 사람은 `aws login --profile campuspolio`의 임시 자격 증명을 쓴다. 로컬의 Terraform도 이 프로필로 실행한다. 콘솔의 Session Manager로 접속해도 된다.
  - GitHub Actions는 OIDC로 인증한다.
  - Aurora 접속(스키마 확인 등)은 SSM 포트 포워딩(`AWS-StartPortForwardingSessionToRemoteHost`)으로 NAT 인스턴스를 거쳐 한다. 접속 대상은 Aurora 클러스터 엔드포인트다. NAT 인스턴스가 실행 층에 있으므로 접속하려면 실행 층이 떠 있어야 한다. 접속하면 DB가 깨어난다. 배스천 서버를 따로 두지 않고 Aurora를 공개하지 않는다.
  - NAT 인스턴스가 멈추면 Session Manager 접속도 안 되므로 콘솔에서 재부팅한다.
  - 세션 기록(CloudWatch Logs 또는 S3)은 비용이 있으므로 필요할 때만 켠다.

- 켜고 끄는 절차 (실행 층):
  - 켜기: `live/runtime`에서 `terraform plan`을 확인하고 `terraform apply`. 걸리는 시간은 약 5분(추정: NAT 인스턴스 2~3분, Task 시작 2~4분, Spring Boot 시작과 DB 깨우기 포함).
  - 끄기: `live/runtime`에서 `terraform destroy`. 기반 층 디렉터리에서 실행하지 않도록 주의한다.
  - 실수할 수 있는 곳: 기반 층에서 destroy를 실행함(`prevent_destroy`와 디렉터리 분리로 막는다), 끄는 것을 잊음(Budgets 알람), 켠 직후 첫 요청이 DB가 깨어나는 시간에 걸림.
  - 명령을 스크립트로 묶을지는 intent 1에서 정한다.

- 운영 환경: 단일 환경이면 충분하다. dev와 prod를 나누지 않는다. "항상 열린 사이트를 두면서 동시에 개발도 해야 할 때"가 오면 그때 나눈다.

- CI/CD: GitHub Actions를 유지한다. OIDC 인증, 멀티 아키텍처 이미지 빌드, Trivy 검사를 통과한 이미지만 ECR push, 새 Task Definition 리비전 등록, 실행 층이 떠 있으면 ECS 서비스 배포, 워커 Lambda 코드 갱신, Terraform 검사와 terraform plan
  - 서드파티 액션(예: Trivy 액션)은 태그가 아니라 커밋 SHA로 고정한다(공급망 공격 대비).
  - 저장소(pokowoo/CampusPolio)는 공개 저장소다(2026-12-30 확인). 그래서 GitHub의 ARM 러너(`ubuntu-24.04-arm`)와 SARIF 코드 스캐닝 보고서를 무료로 쓸 수 있다(적용할 때 확인).

- 컨테이너 이미지 (2026-12-30 확정):
  - 다단계 빌드: 빌드 단계와 런타임 단계를 나눈다.
    - 빌드 단계: `eclipse-temurin:21-jdk-alpine`에서 Gradle wrapper로 `bootJar`를 만든다. 의존성을 먼저 받아 레이어 캐시를 쓴다. 테스트는 CI에서 따로 돌리고 이미지 빌드에서는 건너뛴다. Spring Boot 레이어 추출(`java -Djarmode=tools -jar app.jar extract --layers`)로 의존성과 앱 코드를 다른 레이어로 나눈다.
    - 빌드 단계는 빌드하는 쪽 CPU에서 네이티브로 돌린다(`FROM --platform=$BUILDPLATFORM ... AS build`). Java 바이트코드는 아키텍처와 상관이 없어 Gradle 빌드는 한 번만 한다.
    - 런타임 단계: `eclipse-temurin:21-jre-alpine`(JRE만, musl 기반). 빌드 단계의 결과 파일만 복사한다. root가 아닌 사용자로 실행하고, 사용자는 `RUN adduser` 없이 숫자 UID(예: `USER 10001`)로 지정해 에뮬레이션이 필요한 `RUN`을 두지 않는다. 컨테이너 메모리에 맞추는 JVM 옵션을 둔다(예: `-XX:MaxRAMPercentage=75`).
    - `.dockerignore`로 `build/`, `.git`, 문서 등을 빌드 컨텍스트에서 뺀다.
  - 베이스 이미지 확인: `eclipse-temurin:21-jre-alpine`과 `21-jdk-alpine`은 `linux/amd64`, `linux/arm64`를 제공한다(2026-12-30 Docker Hub 레지스트리 API로 확인).
  - 멀티 아키텍처: arm64와 amd64를 한 태그(이미지 인덱스)로 올린다.
    - 고른 이유: 로컬 PC(Windows x86_64)에서 같은 태그를 에뮬레이션 없이 띄울 수 있다. ARM64에서 문제가 생기면 이미지를 다시 빌드하지 않고 Task Definition의 CPU 아키텍처만 바꿔 x86으로 되돌릴 수 있다. buildx와 멀티 플랫폼 이미지를 학습한다.
    - 치르는 것: Trivy 검사를 플랫폼마다 한다. 멀티 플랫폼 이미지는 로컬 Docker에 한 번에 올리기 어려워 "검사 뒤 push"를 지키려면 플랫폼별 OCI 아카이브로 내보내 검사하는 단계가 하나 더 생긴다(방법은 intent 9에서 정한다). ECR 저장 용량이 두 배가 되지만 월 몇 센트 수준이다.
  - 헬스 체크: Alpine에는 셸이 있다. 컨테이너 헬스 체크에 쓸 도구(`wget`은 BusyBox에 있음, curl은 없을 수 있음)는 intent 4에서 확인한다.
  - 로컬 도구: Docker Desktop을 설치한다(개인 사용 무료, Windows는 WSL 2 필요). 로컬에서 이미지 빌드, Trivy 검사, 컨테이너 실행을 한다.

- 취약점 검사 (Trivy, 2026-12-30 확정):
  - 실패 기준: 고칠 수 있는 CRITICAL·HIGH가 있으면 실패한다(`trivy image --severity CRITICAL,HIGH --ignore-unfixed --exit-code 1`). 아키텍처마다 검사한다(`--platform linux/arm64`, `--platform linux/amd64`).
  - `--ignore-unfixed`는 수정 버전이 없는 취약점을 결과에서 빼는 옵션이라 그 자체로 검사를 강화하지 않는다. 조치할 수 있는 것으로 실패 기준을 좁혀 빌드가 계속 막히지 않게 하는 용도다. 고칠 수 없는 취약점도 이미지 안에 있으므로 보이게 남긴다.
  - 전체 보고서: 고칠 수 없는 것을 포함한 전체 결과는 실패 없이 SARIF로 GitHub Security 탭(코드 스캐닝)에 올린다.
  - 설정 검사: `trivy config`로 Terraform과 Dockerfile을 검사한다.
  - 예외: `.trivyignore`에 CVE ID, 사유, 다시 볼 날짜를 적는다. 사유 없는 예외는 두지 않는다.
  - 순서: 이미지를 빌드하고 검사한 뒤 통과한 이미지만 ECR에 push한다. 검사하지 않은 이미지는 ECR에 올리지 않는다.
  - Trivy 취약점 DB는 CI에서 캐시한다.
  - 적용 시점: 로컬 검사는 intent 6(첫 배포) 전, CI 실패 기준은 intent 9.

## 비용 원칙

- 선택지가 여럿이면 항상 비용이 가장 적은 쪽을 고른다.

- NAT가 필요하면 AWS NAT Gateway가 아니라 EC2 NAT 인스턴스(t4g.nano, fck-nat)로 구현한다. NAT 인스턴스에 붙는 퍼블릭 IPv4 주소에도 시간당 요금이 있다는 점을 비용에 포함한다.

- NAT 인스턴스는 하나만 둔다. 멈추면 Task 시작, Google 로그인, 메일, 리뷰 요청 접수가 실패하지만 배움용이라 감수한다.

- 인터페이스 VPC 엔드포인트는 고정 비용이 있으므로 쓰지 않는다. S3와 DynamoDB는 무료인 게이트웨이 VPC 엔드포인트를 쓴다.

- SSM 파라미터는 무료인 Standard 등급을 쓴다.

- CloudWatch 로그 보관 기간은 짧게 둔다(예: 7일).

- 시간 단위로 과금되는 것(NAT 인스턴스, 퍼블릭 IPv4, Fargate Task)은 실행 층에 두어 쓰지 않을 때 없앤다. 그래서 로드 밸런서 대신 API Gateway를 쓰고, 실행 층을 destroy한다.

- 비용을 줄이려고 보안을 낮추지 않는다. 예를 들어 NAT를 없애려고 Aurora를 인터넷에 공개하거나 Task를 퍼블릭 서브넷에 두는 방식은 쓰지 않는다. 워커 Lambda를 VPC 밖에 두는 것은 워커가 DB에 접근하지 않기 때문에 가능하다.

### 월 비용 참고 (시드니 온디맨드, 2026-12-30 AWS Price List API 조회, 세금 제외)

단가:

| 항목 | 단가 |
|---|---|
| Fargate ARM vCPU / 메모리 | 시간당 0.03885달러 / GB 시간당 0.00426달러 (0.5 vCPU, 1GB면 시간당 약 0.0237달러, Spot은 더 싸고 가격은 적용할 때 확인) |
| API Gateway HTTP API | 요청 100만 건당 1.29달러 |
| Cloud Map | 리소스당 월 0.10달러, API 호출 100만 건당 1달러 |
| NAT 인스턴스 t4g.nano | 시간당 0.0053달러 |
| 퍼블릭 IPv4 | 시간당 0.005달러 |
| EBS gp3 | GB 월 0.096달러 |
| Aurora Serverless v2 (Standard) | ACU 시간당 0.20달러 (0.5 ACU면 시간당 0.10달러) |
| Aurora 스토리지 / I/O / 백업(무료 할당량 초과분) | GB 월 0.11달러 / 요청 100만 건당 0.22달러 / GB 월 0.023달러 |
| Route 53 공개 호스팅 영역 / 쿼리 | 월 0.50달러(공식 요금 페이지 기준, 추정) / 100만 건당 0.40달러 |
| ECR 저장 | GB 월 0.10달러 |
| CloudWatch Logs 수집 / 보관 | GB당 0.67달러 / GB 월 0.033달러 |
| 인터넷으로 나가는 데이터 | 무료 한도를 넘으면 GB당 0.114달러 |
| ACM 공개 인증서 | 무료(추정) |
| (비교) RDS MySQL db.t4g.micro + gp2 20GB | 시간당 0.025달러 + GB 월 0.138달러, 상시 약 21달러 |
| (비교) ALB + 퍼블릭 IPv4 2개 | 시간당 0.0252달러 + LCU, 상시 약 25.7달러 (쓰지 않음) |

한 달 합계 (추정):

| 항목 | 지금: 개발할 때만 약 100시간 | 나중: 상시 운영 730시간 |
|---|---|---|
| Fargate ARM 0.5 vCPU / 1GB (온디맨드 기준) | 약 2.4달러 | 약 17.3달러 |
| NAT 인스턴스 + 퍼블릭 IPv4 + EBS 8GB(볼륨 크기 추정) | 약 1.1달러 | 약 8.3달러 |
| API Gateway, Cloud Map | 약 0.5달러 | 약 1달러 |
| 기반 비용(Route 53 영역, Aurora 스토리지, ECR, 로그, S3) | 약 2달러 | 약 2달러 |
| Aurora (0.5 ACU 기준, 멈추기까지의 꼬리 시간 포함) | 약 10.6달러(약 106시간) | 깨어 있는 시간에 따라 다름, 최대 약 73달러 |
| 합계 | 약 17달러 | 약 29달러 + Aurora |

- Aurora와 RDS 비교: Aurora가 0.5 ACU로 깨어 있으면 시간당 0.10달러다. 한 달에 약 200시간(하루 6~7시간)보다 오래 깨어 있으면 RDS db.t4g.micro 상시 운영(약 21달러)보다 비싸다. 일시 중지가 연결 하나 때문에 막히면 최소 용량으로 계속 과금되어 월 약 73달러, 부하 때문에 2 ACU로 계속 떠 있으면 월 약 292달러까지 나온다. 그래서 일시 중지를 막는 것들(위 "자동 일시 중지를 깨는 것")을 지키는 것이 비용의 핵심이다. 깨어 있는 동안의 실제 ACU는 부하에 따라 0.5보다 높을 수 있다.

- SQS, DynamoDB, 워커 Lambda는 사용량이 매우 적어 무료 한도 안일 가능성이 크다. 적용할 때 확인한다.

- 무료 크레딧(100달러)으로 몇 달을 쓸 수 있는지, 크레딧을 다 쓰거나 무료 플랜 기간이 끝나면 어떻게 되는지(유료 플랜 전환이 필요한지)는 AWS Settings와 문서에서 확인한다.

## Fargate로 바꾸면서 고칠 코드

이전 문서의 "Lambda 때문에 고칠 코드"를 다시 나눴다.

1. 파일 업로드 (필수, intent 8): API Gateway HTTP API 요청 본문이 최대 10MB라서 서버 multipart 업로드로는 10MB를 넘는 이미지를 받을 수 없다(지금 코드는 multipart 설정이 없어 1MB에서 막힌다). 업로드를 presigned PUT URL 방식으로 바꾸고 업로드 완료를 알리는 API를 둔다(2026-12-30 확정). PresignedUrlRequest DTO가 이미 있다. 완료 API에서 객체 크기와 형식을 다시 확인한다. S3 버킷에 Vercel 도메인 CORS가 필요하다. 프론트 저장소의 `request-project-file-upload.ts`도 함께 바꿔야 한다(브라우저가 S3에 직접 PUT하고 완료 API를 호출). 이 작업은 프론트 저장소에서 한다. 브라우저가 S3로 직접 올리므로 Vercel의 요청 본문 상한도 문제가 되지 않는다.

2. 코드 정리 (intent 4, 첫 배포 전에 한다):
   - Redis 의존성, 설정(`session.store-type: redis`), compose 서비스를 제거한다(사용처 검색 후).
   - S3Config.checkAwsIdentity()의 시작 시 STS 호출을 제거한다.
   - S3 리전을 설정값으로 바꾼다(지금은 `ap-northeast-2` 고정).
   - DB 접속을 TLS로 바꾼다(`useSSL=false`, `allowPublicKeyRetrieval=true` 제거, Aurora `require_secure_transport`에 맞춤).
   - Hikari 설정을 Aurora 자동 일시 중지 기준으로 바꾼다(`minimum-idle: 0`, 짧은 `idle-timeout`, 작은 `maximum-pool-size`).
   - 헬스 체크 경로를 만든다. 인증 없이 열려 있고 DB를 건드리지 않아야 한다. 컨테이너 헬스 체크에 쓸 도구(curl 등)가 베이스 이미지에 있는지 확인한다.
   - Spot 회수에 대비해 Spring Boot graceful shutdown을 켠다.
   - 운영 프로필의 SQL 로그를 info나 warn으로 낮춘다.
   - 운영 프로필에서 Swagger UI와 `api-docs`를 닫을지 정한다.

3. AI 리뷰 비동기 전환 (intent 7, 워커로 옮겨 가는 것):
   - 메인 API: 리뷰 요청 API를 "작업 생성, DynamoDB 저장, SQS 전송, 202와 reviewId 응답"으로 바꾸고, 결과 조회 API를 만든다(주인 확인 포함).
   - 워커: Claude 연결·읽기 타임아웃을 워커 제한 시간보다 짧게 둔다. `ClaudeClient.MAX_TOKENS`(8000)를 그 시간 안에 생성할 수 있는 크기로 다시 정한다.
   - `ProjectReviewService`의 트랜잭션 문제(Claude를 기다리는 동안 DB 연결을 잡음)는 Claude 호출이 워커로 옮겨 가면서 사라진다.
   - PR #23 리뷰의 비차단 제안 두 개를 함께 반영한다: `ErrorCode`의 "프론트는 INPUT_TOO_LARGE와 TRUNCATED를 같은 안내로 처리한다" 주석을 "프론트에 그렇게 처리하도록 요청했다"로 고친다. `request-id` 헤더가 없는 응답의 로그 테스트를 추가한다.
   - 프론트 저장소 변경: 리뷰 요청 뒤 "진행 중 → 결과 조회(폴링)" 흐름으로 바꾼다. 프론트 저장소에서 한다.

4. 워크플로 (intent 9): 기존 세 워크플로(폐쇄한 계정 역할, SSH 배포)를 지우고 새로 만든다. Terraform 검사, 멀티 아키텍처 이미지 빌드, Trivy 실패 기준과 SARIF 보고서, 검사 통과 뒤 ECR push를 넣는다.

5. Dockerfile (intent 6, 첫 배포 전): 지금 Dockerfile(`eclipse-temurin:21-jre`에 미리 빌드한 jar 복사)을 다단계 빌드로 바꾸고 `.dockerignore`를 추가한다(위 "컨테이너 이미지"). 로컬에서 멀티 아키텍처로 빌드하고 Trivy로 검사한다.

## 알려진 위험과 나중에 할 일

- 꺼져 있는 동안: 실행 층이 없으면 사이트 화면은 Vercel에서 열리지만 API는 503으로 응답한다. 프론트가 이 경우 안내를 보여 줄지 정한다(프론트 저장소).

- API Gateway 30초 제한: AI 리뷰가 비동기가 되기 전(intent 6~7 사이)에는 동기 리뷰(약 20초)가 DB가 깨어나는 시간과 겹치면 30초를 넘어 실패할 수 있다.

- API Gateway 10MB 제한: presigned 업로드(intent 8) 전까지는 10MB를 넘는 이미지 업로드가 실패한다(지금 코드는 설정이 없어 원래 1MB에서 막힌다).

- Vercel 프록시 제한 시간: AI 리뷰가 비동기가 되면 오래 걸리는 요청이 없어지므로 이 위험은 줄어든다. 사용자 요청은 API Gateway 30초 제한을 먼저 받는다.

- Fargate Spot 회수: Task가 하나라서 회수되면 새 Task가 뜰 때까지 서비스가 멈춘다.

- Aurora 일시 중지가 실제로 되는지 CloudWatch `ServerlessDatabaseCapacity`와 일시 중지 이벤트로 확인한다. 되지 않으면 비용이 RDS보다 커진다.

- 가비아 NS 위임: 호스팅 영역을 다시 만들면 네임서버가 바뀌어 위임을 다시 해야 한다. 그래서 호스팅 영역은 기반 층에 두고 `prevent_destroy`로 보호한다.

- 쿠키: 브라우저 요청은 Vercel rewrite를 거쳐 같은 도메인으로 가고 백엔드는 쿠키 Domain을 지정하지 않으므로 서드파티 쿠키 문제는 없다. 브라우저가 `api.<도메인>`을 직접 부르게 바꾸면 다시 생기는 위험이다.

- 진입점 직접 호출: 열어 두기로 했다. 나중에 막으려면 Vercel이 비밀 헤더를 붙이고(Next.js middleware, 프론트 변경) 앱 필터가 확인하는 방식을 검토한다.

- CSRF: `csrf.disable()`과 `SameSite=None` 쿠키 조합은 운영 방식과 관계없이 따로 검토한다.

- 상시 운영 전환: 취업 준비를 시작하면 위 "상시 운영으로 바꿀 때 다시 정할 것"을 정한 뒤 실행 층을 계속 둔다.

- MSA: AI 리뷰를 비동기 워커로 나누는 것이 첫 서비스 분리다. 다른 도메인은 지금 나누지 않는다. 엔티티가 다른 도메인 엔티티를 직접 참조하고(`UserProfile`, `Portfolio`, `RefreshToken` → `User`, `PortfolioProject` → `Project`) DB에도 도메인을 넘는 FK가 많으므로, 새 코드에서 다른 도메인의 Repository를 직접 부르지 않고 그 도메인의 서비스를 거친다. 나중에 서비스를 더 나누면 ECS 서비스를 하나씩 늘리고 같은 API Gateway 뒤에 경로를 추가한다.

## 미정 항목

- 실행 층이 기반 층 값을 읽는 방법(data source 또는 원격 state), 켜고 끄는 명령을 스크립트로 묶을지 (intent 1)
- 모듈별 최종 리소스 배치 (각 intent)
- Hikari 최종 값 (intent 4)
- 운영 프로필 Swagger 공개 여부 (intent 4)
- SQS 최대 수신 횟수, 워커 제한 시간, 가시성 제한 시간 (intent 7)
- 꺼져 있을 때 프론트 안내 (프론트 저장소)
- 상시 운영으로 바꿀 때 다시 정할 것 (위 목록)

## 적용할 때 확인

- 0 ACU 자동 일시 중지를 지원하는 Aurora MySQL 버전
- Terraform과 AWS provider 버전, `aws_rds_cluster`의 write-only 마스터 비밀번호 인수와 Serverless v2 최소 0 ACU·대기 시간 설정 지원
- Fargate Spot 가격(시드니, ARM64)
- Cloud Map 네임스페이스 종류에 따른 Route 53 프라이빗 호스팅 영역 요금, VPC Link(V2) 요금
- 가비아 DNS 관리에서 서브도메인 NS 레코드를 넣을 수 있는지
- 컨테이너 헬스 체크 도구가 베이스 이미지에 있는지
- fck-nat AMI에 SSM 에이전트가 들어 있는지
- Redis 세션 설정 때문에 지금 코드가 Redis 없이 시작하지 못하는지
- Bedrock 시드니 리전 Claude 모델 지원
- 무료 플랜 크레딧 조건과 남은 크레딧
- GitHub ARM 러너(`ubuntu-24.04-arm`)와 SARIF 코드 스캐닝이 공개 저장소에서 무료인지
- Alpine 런타임 이미지에 컨테이너 헬스 체크 도구가 있는지, Gradle wrapper가 Alpine JDK 이미지에서 도는지
- 멀티 플랫폼 이미지를 push 전에 플랫폼별로 검사하는 방법(OCI 아카이브 등)

## 시작 전에 로컬에 설치할 것

- Terraform 1.11 이상, Session Manager 플러그인, TFLint(AWS 규칙 플러그인), Trivy
- Docker Desktop(WSL 2 포함, buildx 사용)
- `.gitignore`에 `*.tfstate`, `*.tfvars`, `.terraform/` 추가

## AI-DLC 진행 계획 (변경 하나당 intent 하나)

1. 기반 층 1: infra 스코프. bootstrap(state 버킷), Budgets, VPC와 서브넷, S3·DynamoDB 게이트웨이 엔드포인트, 파일 S3 버킷, ECR, SSM 파라미터. 실행 층 뼈대(NAT 인스턴스와 기본 경로만). Terraform 작성 기준(버전 고정, lock 파일, 태그, 파일 구성)과 로컬 검사(fmt, validate, TFLint, `trivy config`)를 이 단계부터 적용한다. 확인: 로컬 검사 통과, Session Manager로 NAT 인스턴스 접속, 실행 층 apply와 destroy를 한 번씩 해 본다.

2. 기반 층 2: infra 스코프. Aurora MySQL Serverless v2(최소 0, 최대 2 ACU, 대기 300초, `wait_timeout`, `require_secure_transport`). 확인: 포트 포워딩으로 접속, 연결을 끊은 뒤 일시 중지 이벤트 확인.

3. Flyway 도입: express 스코프. `V1__init.sql`(기준: `db-schema.md`)을 만들고 로컬 MySQL 8.0에서 Flyway 적용과 `ddl-auto: validate` 시작을 확인한다. AWS 없이 검증한다.

4. 코드 정리(위 "Fargate로 바꾸면서 고칠 코드" 2번): refactor 스코프. 확인: 로컬 테스트와 로컬 실행

5. 진입점과 DNS: infra 스코프. Route 53 위임 호스팅 영역, 가비아 NS 위임(콘솔, 한 번), ACM 인증서, API Gateway HTTP API 커스텀 도메인, VPC Link, Cloud Map. 확인: `https://api.<도메인>`이 503으로 응답한다(Task 없음).

6. Fargate 배포: infra 스코프. Dockerfile 다단계 빌드와 `.dockerignore`(위 "Fargate로 바꾸면서 고칠 코드" 5번), 로컬 멀티 아키텍처 빌드와 Trivy 검사. 기반 층에 ECS 클러스터·Task Definition·IAM 역할·로그 그룹, 실행 층에 ECS 서비스. 검사를 통과한 이미지로 첫 배포(새 Aurora에 Flyway V1 적용), Vercel `NEXT_PUBLIC_API_BASE_URL`을 `https://api.<도메인>`으로 설정. 확인: Trivy 검사 통과, 사이트에서 로그인과 조회

7. AI 리뷰 비동기 전환(위 3번, 프론트 저장소 변경 포함): SQS와 DLQ, DynamoDB, 워커 Lambda, 메인 API 202와 조회 API. compose로 단계 구성. 확인: 리뷰 요청 뒤 폴링으로 결과 확인

8. presigned 업로드 전환(위 1번, 프론트 저장소 변경 포함): compose로 단계 구성. 확인: 100MB 이미지 업로드

9. CI/CD 전환(위 4번): infra 스코프. GitHub Actions OIDC, Terraform 검사와 terraform plan(PR), 멀티 아키텍처 이미지 빌드, 플랫폼별 Trivy 검사(실패 기준과 SARIF 보고서), 통과한 이미지만 ECR push, Task Definition 등록, ECS 배포, 워커 Lambda 코드 갱신. 확인: 취약점이 있는 이미지가 막히는지, main-v2 push로 배포

나중: 상시 운영 전환. 위 "상시 운영으로 바꿀 때 다시 정할 것"을 정한다. 스코프는 그때 compose로 정한다.

intent 7과 8의 순서는 바꿀 수 있다. 둘 다 API Gateway 제한(30초, 10MB) 때문에 필요하고 둘 다 프론트 저장소 변경이 함께 간다.

Practices Discovery에서 정할 내용: 통합 브랜치 main-v2, 기존 JUnit 테스트 유지, IaC 도구 Terraform(HashiCorp Style Guide, AWS Prescriptive Guidance, 모듈 직접 작성, fmt·validate·TFLint·`trivy config` 검사), 배포는 GitHub Actions, 컨테이너는 다단계 빌드와 멀티 아키텍처, 취약점 검사는 Trivy(고칠 수 있는 CRITICAL·HIGH에서 실패, 전체 결과는 SARIF 보고서)
