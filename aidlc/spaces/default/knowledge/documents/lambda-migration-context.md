# CampusPolio Lambda 전환 컨텍스트

> **상태: 폐기, fargate 문서로 대체.**
> 대체 문서: `fargate-migration-context.md` (목표 구조는 `architecture-fargate-target.md`)
> 메인 API를 Lambda 대신 ECS Fargate에서 실행하기로 바꾸면서(2026-12-30) 더 이상 쓰지 않는다. 이 문서를 새 인프라 설계의 기준으로 쓰지 않는다. 기록용으로만 남긴다.

## 목적

- 배움용 프로젝트이고 트래픽은 매우 적다.

- 요청이 올 때마다 EC2를 켜고 끄는 게 번거로워서 Lambda로 옮긴다.

- 이전 AWS 계정은 비밀값 노출 때문에 폐쇄했고 리소스도 모두 지웠다. 새 계정에서 처음부터 다시 만든다.

- 이번 작업으로 Terraform IaC와 서버리스 전환 경험을 쌓고 프로젝트 완성도를 높인다.

## 현재 코드 (기준 브랜치: main-v2)

- Spring Boot 3.5, Java 21, Gradle, JPA, MySQL(RDS), Spring Security

- 인증: Google ID Token을 검증한 뒤 JWT를 HttpOnly 쿠키(accessToken, refreshToken, SameSite=None, Secure)로 발급하고 STATELESS로 운영한다. Refresh Token은 MySQL RefreshToken 테이블에 SHA-256 해시로 저장하고 교체(rotation)한다.

- Redis: build.gradle에 spring-boot-starter-data-redis와 spring-session-data-redis가 있고 application-prod.yml에 session.store-type: redis가 있다. 확인한 코드에서는 쓰는 곳이 없었다. portfolio, user, profile 서비스와 테스트는 확인하지 못했으므로 RedisTemplate와 HttpSession 사용처를 검색해야 한다.

- 파일: S3에 저장한다. 업로드는 서버가 multipart로 받는다(이미지 최대 100MB, REVIEW_SOURCE 코드 파일 1MB). 조회는 presigned GET URL(5분)로 한다.

- 외부 호출: Google 공개키(googleapis.com), Gmail SMTP(smtp.gmail.com:587), Claude API(api.anthropic.com), S3, 앱 시작 시 STS(S3Config.checkAwsIdentity)

- AI 리뷰(ProjectReviewService): 코드 파일 최대 20개(업로드 시 `PROJECT_REVIEW_FILE_LIMIT_EXCEEDED`로 제한), 파일당 2만 자를 프롬프트에 넣고 Claude를 동기로 한 번 호출한다. 체감 처리 시간은 약 20초다. Claude 호출·응답 오류는 502로 응답한다(PR #20~#23). ClaudeConfig의 RestClient에 타임아웃이 없다.
  - 수정함(2026-12-29, 브랜치 fix/review-max-tokens): `max_tokens` 3000에서 리뷰 JSON이 잘려 `PROJECT_REVIEW_PARSE_ERROR`가 나던 문제. `ClaudeClient.MAX_TOKENS`를 8000으로 올리고, 응답의 `stop_reason`이 `max_tokens`이면 새 오류 `PROJECT_REVIEW_TRUNCATED`를 던지도록 했다. 테스트 `ClaudeClientTest` 3개 추가. 프롬프트의 "전체 응답은 3000자 이내" 문구는 모델에게 하는 안내일 뿐 강제 상한이 아니다.
  - 참고: `ProjectReviewService`에 `@Transactional(readOnly = true)`가 클래스 단위로 붙어 있어 Claude를 기다리는 동안 DB 연결을 잡고 있다. 계획 4(코드 정리)에서 Claude 호출을 트랜잭션 밖으로 빼는 것을 검토한다.

- 설정: ddl-auto: validate, org.hibernate.SQL: debug

- 프론트: Vercel(campus-polio.vercel.app). CORS에 등록되어 있다. 프론트 코드는 별도 저장소 https://github.com/Tim3208/CampusPolio_FE 에 있다. 이 저장소(pokowoo/CampusPolio)의 작성자는 백엔드만 담당했고, 이 저장소는 백엔드만 다룬다.

- 프론트와 백엔드의 연결 구조(프론트 main 브랜치에서 확인): 브라우저는 백엔드를 직접 부르지 않는다. 브라우저는 같은 도메인의 `/api/...`(campus-polio.vercel.app/api/...)로 요청하고, Next.js rewrite(`next.config.ts`)가 환경 변수 `NEXT_PUBLIC_API_BASE_URL`의 백엔드로 넘긴다. 서버 렌더링(SSR) 요청은 그 주소로 직접 가며 `accessToken` 쿠키를 헤더에 실어 보낸다. 요청에는 `credentials: "include"`가 켜져 있다.

- 쿠키 도메인: 백엔드(AuthController, UserController)는 쿠키에 `Domain` 속성을 지정하지 않는다. 브라우저가 보는 응답 주소가 vercel.app이므로 쿠키는 campus-polio.vercel.app의 퍼스트파티 쿠키로 저장된다.

- 프론트 업로드: `src/entities/project/api/request-project-file-upload.ts`가 `FormData`(multipart)로 `/api/projects/{id}/files?purpose=...`에 보낸다. 100MB 업로드를 위해 `proxyClientMaxBodySize: "110mb"`를 설정했다.

- 프론트 Google 로그인: Google Identity Services로 받은 idToken을 `POST /api/auth/login`에 `{ idToken }`으로 보낸다(`NEXT_PUBLIC_GOOGLE_CLIENT_ID`).

- 기존 배포: GitHub Actions로 Docker Hub에 push한 뒤 EC2에 SSH로 접속해 docker compose(backend, redis, nginx)를 실행한다. 별도로 OIDC로 ECR에 push하는 실험용 워크플로(build-and-push-ecr.yml)가 있다.

- 보안: master 브랜치 기록에 예전 DB 접속 정보가 남아 있다. 그 계정은 폐쇄했다. 새 환경에서는 비밀값을 절대 코드나 git에 두지 않는다.

## 확정한 방향

- 작업 순서: 한 번에 많이 바꾸지 않는다. Terraform 기반 인프라(Lambda 제외)를 먼저 만들고, Flyway를 로컬에서 검증한 다음, Lambda를 올린다. Lambda에는 처음에 현재 코드를 그대로 올려 인프라를 검증하고, 코드 수정은 그 뒤에 한다. 순서는 아래 "AI-DLC 진행 계획"을 따른다.

- IaC 우선: 목표가 IaC 학습이므로 Terraform으로 할 수 있는 것은 Terraform으로 만든다(Budgets 포함). 사람의 AWS 접근(IAM Identity Center, IAM 사용자)은 Terraform으로 만들지 않는다(아래 "AWS 계정 유형" 참고).

- AWS 계정 유형 (2026-12-29 확정):
  - 새로운 AWS 경험(소셜 로그인, 프로젝트 단위, 무료 크레딧 100달러)의 프로젝트를 쓴다. 계정 930848659732, 리전 `ap-southeast-2`.
  - 사람의 접근 권한은 AWS가 관리한다(관리형 IAM, SCP/RCP). 작성자 혼자 쓰므로 IAM Identity Center나 팀 멤버 설정은 하지 않는다.
  - 로컬 인증은 `aws login --profile campuspolio`로 받는 임시 자격 증명을 쓴다(12시간 유효, 90일까지 브라우저 없이 갱신). 로컬 Terraform도 이 프로필로 실행한다. 확인한 역할은 `AccountFullAccessRole`이다.
  - 사용자 확인 기준: 계획한 서비스 모두 무료 플랜에서 쓸 수 있다. 서비스가 동작하지 않으면 `aws freetier get-account-plan-state`와 지원 서비스 목록을 확인한다.
  - 모든 리전 리소스는 `ap-southeast-2`에만 만든다(다른 리전 불가).
  - 지출 한도와 청구는 AWS Settings에서, Budgets는 Billing and Cost Management에서 관리한다.

- Terraform으로 할 수 없어 콘솔에서 하는 것 (최소한만):
  - 프로젝트(계정) 생성
  - `aws login`으로 로컬 자격 증명 받기

- Terraform 비밀값 처리: Terraform 상태 파일에는 리소스 값이 평문으로 남으므로 비밀값을 상태에 넣지 않는다.
  - RDS 비밀번호와 SSM 파라미터 값은 상태에 저장되지 않는 write-only 인수(`password_wo`, `value_wo`)를 쓴다. Terraform 1.11 이상과 이를 지원하는 AWS provider 버전이 필요하므로 적용할 때 확인한다.
  - write-only 인수를 쓸 수 없으면 SSM 파라미터를 자리표시 값으로 만들고 `lifecycle { ignore_changes = [value] }`를 둔 뒤 실제 값은 콘솔이나 CLI로 넣는다.
  - RDS `manage_master_user_password`(Secrets Manager)는 비밀 하나마다 월 요금이 있어 비용 원칙에 따라 쓰지 않는다.

- 리전: `ap-southeast-2`(시드니). 새 AWS 계정(새로운 AWS 경험, 무료 크레딧 100달러)의 크레딧을 쓰려면 이 리전을 써야 해서 골랐다. 레거시는 서울(`ap-northeast-2`)이었다. Vercel → Lambda → RDS 왕복이 서울보다 길어지는 지연 시간은 배움용이라 감수한다. Vercel 함수 리전도 가까운 곳으로 맞출 수 있는지 나중에 확인한다.

- 실행 방식: Lambda Web Adapter를 넣은 컨테이너 이미지(ECR). Dockerfile에 어댑터 COPY 한 줄을 추가하고 버전은 적용할 때 최신으로 확인한다. 메모리 2048MB, 제한 시간 120초, 예약 동시성 5

- 진입점: Lambda Function URL. API Gateway는 약 30초 제한이 있어 AI 리뷰가 끊길 수 있으므로 쓰지 않는다. 전환할 때 Vercel의 `NEXT_PUBLIC_API_BASE_URL`을 Function URL로 바꾼다. 프론트 코드는 이것 때문에 고칠 필요가 없다.

- 네트워크: VPC 프라이빗 서브넷. 외부 API가 3개라서 NAT 인스턴스(t4g.nano, fck-nat)를 쓰고 NAT Gateway는 비용 때문에 쓰지 않는다. S3는 게이트웨이 VPC 엔드포인트(무료)로 연결한다.

- DB: RDS MySQL db.t4g.micro. RDS Proxy 대신 Hikari maximum-pool-size 2와 예약 동시성 5로 연결 수를 제한한다.

- 비밀값: SSM Parameter Store SecureString(DB 비밀번호, JWT_SECRET, CLAUDE_API_KEY, MAIL_PASSWORD 등)

- Terraform: 상태는 S3 백엔드에 use_lockfile = true로 저장한다. 상태 버킷은 bootstrap 폴더에서 따로 만들고 버전 관리, 서버 측 암호화, 퍼블릭 접근 차단을 켠다. 모듈은 network, database, storage, app으로 나눈다. 모듈은 한 번에 모두 적용하지 않고 bootstrap, network, database, storage 순서로 하나씩 apply하고 확인한다(예: network 후 Session Manager로 NAT 인스턴스 접속 확인, database 후 포트 포워딩으로 RDS 접속 확인). app 모듈은 Lambda 단계에서 만든다. Lambda에 lifecycle { ignore_changes = [image_uri] }를 둔다. *.tfstate와 *.tfvars는 git에 올리지 않는다. terraform apply는 사람이 plan을 확인한 뒤 직접 실행한다.

- 스키마: Flyway를 도입한다(flyway-core, flyway-mysql). 현재 스키마 전체를 V1__init.sql로 만들고 ddl-auto: validate는 유지한다. 빈 RDS에서는 validate 때문에 앱이 시작하지 못하므로 Flyway가 꼭 필요하다.

- 새 계정에서 가장 먼저 AWS Budgets 알람을 만든다.

- 접근 방식 (액세스 키 없음):
  - EC2(NAT 인스턴스) 접속은 SSM Session Manager만 쓴다. SSH 키 페어를 만들지 않고 보안 그룹에 22번 인바운드를 두지 않는다.
  - NAT 인스턴스에 `AmazonSSMManagedInstanceCore` 정책이 붙은 인스턴스 프로파일을 연결한다. NAT 인스턴스는 퍼블릭 서브넷에서 인터넷으로 SSM에 연결하므로 SSM용 인터페이스 VPC 엔드포인트는 만들지 않는다.
  - fck-nat AMI(Amazon Linux 2023 기반)에 SSM 에이전트가 들어 있는지 적용할 때 확인한다.
  - IAM 액세스 키(장기 자격 증명)는 만들지 않는다. 사람은 `aws login --profile campuspolio`의 임시 자격 증명을 쓴다. 로컬의 Terraform도 이 프로필로 실행한다. 콘솔의 Session Manager로 접속해도 된다.
  - GitHub Actions는 OIDC로 인증한다.
  - RDS 접속(스키마 확인 등)은 SSM 포트 포워딩(`AWS-StartPortForwardingSessionToRemoteHost`)으로 NAT 인스턴스를 거쳐 한다. 배스천 서버를 따로 두지 않고 RDS를 공개하지 않는다.
  - NAT 인스턴스가 멈추면 Session Manager 접속도 안 되므로 콘솔에서 재부팅한다.
  - 세션 기록(CloudWatch Logs 또는 S3)은 비용이 있으므로 필요할 때만 켠다.

## 비용 원칙

- 선택지가 여럿이면 항상 비용이 가장 적은 쪽을 고른다.

- NAT가 필요하면 AWS NAT Gateway가 아니라 EC2 NAT 인스턴스(t4g.nano, fck-nat)로 구현한다. NAT 인스턴스에 붙는 퍼블릭 IPv4 주소에도 시간당 요금이 있다는 점을 비용에 포함한다.

- NAT 인스턴스는 하나만 둔다. 멈추면 Google 로그인, 메일, AI 리뷰가 실패하지만 배움용이라 감수한다.

- 인터페이스 VPC 엔드포인트는 고정 비용이 있으므로 쓰지 않는다. S3는 무료인 게이트웨이 VPC 엔드포인트를 쓴다.

- SSM 파라미터는 무료인 Standard 등급을 쓴다.

- CloudWatch 로그 보관 기간은 짧게 둔다(예: 7일).

- 비용을 줄이려고 보안을 낮추지 않는다. 예를 들어 NAT를 없애려고 Lambda를 VPC 밖에 두고 RDS를 인터넷에 공개하는 방식은 쓰지 않는다.

## Lambda 때문에 고칠 코드

1. 파일 업로드: Lambda 요청 본문은 최대 6MB다. 이미지 업로드를 presigned PUT URL 방식으로 바꾸고 업로드 완료를 알리는 API를 둔다. PresignedUrlRequest DTO가 이미 있다. S3 버킷에 Vercel 도메인 CORS가 필요하다. 프론트 저장소의 `request-project-file-upload.ts`도 함께 바꿔야 한다(브라우저가 S3에 직접 PUT하고 완료 API를 호출). 이 작업은 프론트 저장소에서 한다.

2. S3Config.checkAwsIdentity()의 시작 시 STS 호출을 제거한다.

3. Redis 의존성, 설정, compose 서비스를 제거한다(사용처 검색 후).

4. Claude RestClient에 연결·읽기 타임아웃을 설정한다. 읽기 타임아웃은 Lambda 제한 시간(120초)보다 짧게 두고, ClaudeClient.MAX_TOKENS(현재 8000)를 그 시간 안에 생성할 수 있는 크기로 다시 정한다. 타임아웃이 나면 지금처럼 PROJECT_REVIEW_UPSTREAM_ERROR(502)로 응답한다.

   - ProjectReviewService는 클래스 전체가 `@Transactional(readOnly = true)`라서 Claude 호출(약 20초) 동안 DB 커넥션을 잡고 있다. Hikari 풀이 2개라 리뷰 요청 두 개면 풀이 바닥난다. DB 조회만 트랜잭션 안에서 하고 파일 다운로드와 Claude 호출은 트랜잭션 밖으로 뺀다.

5. Hikari 풀 크기를 줄인다(maximum-pool-size 2, minimum-idle 1).

6. 운영 프로필의 SQL 로그를 info나 warn으로 낮춘다.

## 알려진 위험과 나중에 할 일

- 콜드 스타트가 10초 안팎일 수 있다. 배움용이라 감수하고, 나중에 zip 배포와 SnapStart를 검토한다.

- Lambda Web Adapter readiness 체크가 실패하면 AWS_LWA_READINESS_CHECK_PATH를 인증 없이 열린 경로로 지정한다.

- (정정) 처음에는 프론트(vercel.app)와 API(lambda-url.on.aws)의 도메인이 달라 쿠키가 서드파티 쿠키가 된다고 보았다. 프론트 코드를 확인해 보니 브라우저 요청은 Vercel rewrite를 거쳐 같은 도메인으로 가고 백엔드는 쿠키 Domain을 지정하지 않으므로, 이 위험은 해당하지 않는다. 브라우저가 Function URL을 직접 부르게 바꾸면 다시 생기는 위험이다.

- Vercel 프록시 제한 시간 확인 필요: 모든 요청(AI 리뷰 포함)이 Vercel rewrite를 거친다. Vercel 쪽 제한 시간이 AI 리뷰 처리 시간보다 짧으면 Lambda 제한 시간(120초)과 관계없이 거기서 끊긴다. 아직 확인하지 않았다.

- Function URL은 Vercel을 거치지 않고도 직접 호출할 수 있다(인증 없는 공개 주소). 이를 그대로 둘지는 아직 정하지 않았다.

## 나중에 할 일: MSA 전환 방향

- 목표는 MSA 경험이다. 트래픽이 매우 적은 배움용 프로젝트라 성능상 이득은 거의 없고 관리할 것이 늘어난다는 점을 알고 진행한다.

- 범위: Lambda 전환(아래 계획 1~6)을 끝낸 뒤 AI 리뷰(`ProjectReviewService`)만 별도 서비스로 나눈다. 다른 도메인은 지금 나누지 않는다.

- 비동기 전환(SQS)은 나중에 한다: 분리할 때 API → SQS 리뷰 큐 → 리뷰 Lambda → Claude 순서의 비동기 방식으로 바꾼다. 프론트는 "요청 → 진행 중 → 결과 조회(폴링)" 흐름으로 바뀌고, 리뷰 상태(대기, 진행 중, 완료, 실패)는 기존 RDS 테이블에 둔다. 실패한 작업은 DLQ로 보낸다. 지금은 처리 시간이 약 20초로 Lambda 제한 시간(120초) 안에 들어오므로 동기 방식을 유지한다. 워크숍 예제의 Lambda MicroVM은 리뷰가 코드를 읽기만 하므로 쓰지 않는다. 나중에 리뷰가 사용자의 코드를 실제로 빌드·실행하게 되면 MicroVM을 검토한다. Claude API 대신 Amazon Bedrock(Converse API)을 쓰면 `CLAUDE_API_KEY`가 필요 없어지므로 분리할 때 함께 검토한다(시드니 리전 모델 지원 확인 필요).

- AI 리뷰를 고른 이유: 처리 시간이 길어(Claude API 호출) 따로 떼어 낼 이유가 분명하다. 다른 도메인과 얼마나 엮여 있는지(프로젝트, 프로젝트 파일, S3 접근 등)는 그때 코드를 확인해 분리 범위를 정한다.

- 인프라 쪽 방향: Terraform app 모듈을 재사용해 서비스용 Lambda와 Function URL을 하나 더 만든다. 프론트의 Vercel rewrite(프론트 저장소 `next.config.ts`)에 리뷰 경로 규칙을 추가해 그 서비스로 보낸다. VPC, NAT 인스턴스, SSM 접속 방식은 함께 쓴다.

- 코드와 DB 쪽 어려움 (현재 상태): 엔티티가 다른 도메인 엔티티를 직접 참조하고(`UserProfile`, `Portfolio`, `RefreshToken` → `User`, `PortfolioProject` → `Project`), DB에도 도메인을 넘는 FK가 많다. 나누는 서비스는 다른 도메인을 ID로만 참조하고 필요한 데이터는 API로 받는다. 여러 도메인을 한 트랜잭션으로 바꾸는 작업이 있으면 이벤트나 보상 처리로 바꿔야 한다.

- 인증: JWT라서 나눈 서비스는 토큰 검증만 하면 된다. 서명 키를 공유하거나 공개키 방식(RS256)으로 바꾸는 것을 그때 정한다.

- DB: 서비스마다 RDS를 따로 두지 않는다(비용 원칙). 처음에는 같은 RDS에서 테이블 소유권만 나눈다.

- 지금부터 지킬 규칙:
  1. Terraform app 모듈은 함수 이름, 이미지, 메모리 등을 입력으로 받아 여러 번 쓸 수 있게 만든다(계획 3에서 적용).
  2. 새 코드에서 다른 도메인의 Repository를 직접 부르지 않고 그 도메인의 서비스를 거친다. 나중에 서비스 호출을 API 호출로 바꾸기 쉽게 하기 위해서다.

## AI-DLC 진행 계획 (변경 하나당 intent 하나)

1. Terraform 기반 인프라 (Lambda 제외): infra 스코프. 상태 버킷(bootstrap), Budgets, VPC와 서브넷, NAT 인스턴스(SSM 인스턴스 프로파일), S3 게이트웨이 엔드포인트, RDS, S3 버킷, SSM 파라미터. 모듈별로 나눠 apply하고 확인한다.

2. Flyway 도입: express 스코프. `V1__init.sql`(기준: `db-schema.md`)을 만들고 로컬 MySQL에서 Flyway 적용과 `ddl-auto: validate` 시작을 확인한다. AWS 없이 검증한다.

3. Lambda 배포: infra 스코프. Terraform app 모듈(ECR, Lambda, Function URL, IAM 역할), Dockerfile에 Lambda Web Adapter 추가, 현재 코드 이미지로 첫 배포, Vercel `NEXT_PUBLIC_API_BASE_URL` 전환.

4. Lambda에 맞게 코드 정리(위 2~6번): refactor 스코프

5. presigned 업로드 전환(위 1번, 프론트 저장소 변경 포함): compose로 단계 구성

6. CI/CD 전환(GitHub Actions OIDC로 ECR push, Lambda 배포, terraform plan): infra 스코프

7. AI 리뷰 서비스 분리(위 "나중에 할 일: MSA 전환 방향"): 1~6을 마친 뒤 진행한다. 스코프는 그때 compose로 정한다.

Practices Discovery에서 정할 내용: 통합 브랜치 main-v2, 기존 JUnit 테스트 유지, IaC 도구 Terraform, 배포는 GitHub Actions
