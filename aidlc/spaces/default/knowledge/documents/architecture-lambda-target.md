# CampusPolio 목표 아키텍처 (Lambda)

> **상태: 폐기, fargate 문서로 대체.**
> 대체 문서: `architecture-fargate-target.md` (결정 근거는 `fargate-migration-context.md`)
> 메인 API를 Lambda 대신 ECS Fargate에서 실행하기로 바꾸면서(2026-12-30) 더 이상 쓰지 않는다. 이 문서를 새 인프라 설계의 기준으로 쓰지 않는다. 아래는 폐기 전의 내용이다.
>
> (폐기 전 상태: 목표 구조, 아직 만들지 않음.)
> `lambda-migration-context.md`의 "확정한 방향"을 그림과 표로 옮긴 문서다. 결정의 근거와 세부 내용은 그 문서가 기준이다.
> 이전 EKS 구조는 `architecture-eks-legacy.md`에 있고 사용하지 않는다.
> "미정"으로 표시한 항목은 아직 결정하지 않은 것이다. 추측으로 채우지 않는다.

## 개요

- 새 AWS 계정에 처음부터 만든다. 가장 먼저 AWS Budgets 알람을 만든다.
- 리전: `ap-southeast-2` (시드니). 새 AWS 계정의 무료 크레딧(100달러)을 쓰려면 이 리전을 써야 해서 골랐다. 레거시 구조는 서울(`ap-northeast-2`)이었다. 한국 사용자 기준으로 서울보다 지연 시간이 길어지는 것은 감수한다.
- 프론트는 Vercel(`campus-polio.vercel.app`)에 그대로 둔다. 프론트 코드는 별도 저장소 https://github.com/Tim3208/CampusPolio_FE 에 있다.
- 브라우저는 Function URL을 직접 부르지 않는다. 같은 도메인의 `/api/...`로 요청하면 Vercel의 Next.js rewrite가 `NEXT_PUBLIC_API_BASE_URL`(Function URL)로 넘긴다.
- 백엔드는 Spring Boot 컨테이너 이미지를 Lambda Web Adapter로 Lambda에서 실행한다. 진입점은 Lambda Function URL이다.
- Lambda와 RDS는 VPC 프라이빗 서브넷에 둔다. 외부 API는 NAT 인스턴스로, S3는 게이트웨이 VPC 엔드포인트로 나간다.
- 인프라는 Terraform으로 관리한다.

## 비용 원칙

- 선택지가 여럿이면 항상 비용이 가장 적은 쪽을 고른다.
- NAT가 필요하면 AWS NAT Gateway가 아니라 EC2 NAT 인스턴스(t4g.nano, fck-nat)로 구현한다. NAT 인스턴스의 퍼블릭 IPv4 주소 요금도 비용에 포함한다.
- NAT 인스턴스는 하나만 둔다(단일 장애점, 배움용이라 감수).
- 인터페이스 VPC 엔드포인트는 고정 비용이 있으므로 쓰지 않는다. S3는 무료인 게이트웨이 VPC 엔드포인트를 쓴다.
- SSM 파라미터는 무료인 Standard 등급을 쓴다.
- CloudWatch 로그 보관 기간은 짧게 둔다(예: 7일).
- Lambda는 컨테이너 이미지를 VPC 밖의 AWS 내부 경로로 받으므로 이미지 Pull에는 NAT 비용이 들지 않는다.
- 비용을 줄이려고 보안을 낮추지 않는다. NAT를 없애려고 Lambda를 VPC 밖에 두고 RDS를 인터넷에 공개하는 방식은 쓰지 않는다.

## 접근 방식 (액세스 키 없음)

- EC2(NAT 인스턴스) 접속은 SSM Session Manager만 쓴다. SSH 키 페어 없음, 보안 그룹 22번 인바운드 없음
- NAT 인스턴스에 `AmazonSSMManagedInstanceCore` 정책의 인스턴스 프로파일을 연결한다. SSM 연결은 퍼블릭 서브넷에서 인터넷으로 하므로 SSM용 인터페이스 VPC 엔드포인트는 만들지 않는다.
- IAM 액세스 키는 만들지 않는다. 새로운 AWS 경험 프로젝트라 사람의 접근 권한은 AWS가 관리하고, 작성자는 `aws login --profile campuspolio`의 임시 자격 증명을 쓴다. 로컬 Terraform도 이 프로필로 실행한다. IAM Identity Center는 쓰지 않는다(혼자 사용).
- GitHub Actions는 OIDC로 인증한다.
- RDS 접속은 SSM 포트 포워딩(`AWS-StartPortForwardingSessionToRemoteHost`)으로 NAT 인스턴스를 거친다. 배스천 서버 없음, RDS 비공개
- 세션 기록 저장은 비용이 있으므로 필요할 때만 켠다.

```mermaid
flowchart LR
  person["개발자"] -->|"aws login (임시 자격 증명)"| login["AWS 로그인<br/>(campuspolio 프로필)"]
  person -->|"Session Manager"| ssmsvc["AWS SSM"]
  ssmsvc --> natinst["NAT 인스턴스<br/>(SSM 에이전트, 인스턴스 프로파일)"]
  natinst -->|"포트 포워딩 3306"| rdsdb[("RDS MySQL")]
```

## 요청 흐름 다이어그램

```mermaid
flowchart LR
  user["사용자<br/>(웹 브라우저)"]
  vercel["Vercel 프론트<br/>campus-polio.vercel.app"]
  furl["Lambda Function URL<br/>(lambda-url.on.aws)"]

  user -->|"화면 로드, /api 요청 (같은 도메인 쿠키)"| vercel
  vercel -->|"rewrite 및 SSR 요청"| furl

  subgraph aws["AWS 새 계정"]
    subgraph vpc["VPC"]
      subgraph pub["Public Subnet"]
        nat["NAT 인스턴스<br/>(t4g.nano, fck-nat)"]
      end
      subgraph priv["Private Subnet"]
        app["Lambda<br/>Spring Boot + Lambda Web Adapter<br/>2048MB, 120초, 예약 동시성 5"]
        rds[("RDS MySQL<br/>db.t4g.micro")]
      end
      s3ep["S3 게이트웨이<br/>VPC 엔드포인트"]
    end
    s3["S3 버킷<br/>(파일 저장)"]
    ecr["Amazon ECR<br/>(컨테이너 이미지)"]
    ssm["SSM Parameter Store<br/>(SecureString)"]
  end

  ext["외부 API<br/>googleapis.com<br/>smtp.gmail.com:587<br/>api.anthropic.com"]

  furl --> app
  app -->|"Hikari 풀 최대 2"| rds
  app --> s3ep --> s3
  app --> nat --> ext
  ecr -.->|"이미지"| app
  ssm -.->|"비밀값"| app
  user -->|"presigned GET / PUT"| s3
```

실선은 요청과 데이터 흐름, 점선은 Lambda가 실행에 필요한 이미지와 비밀값을 받는 흐름이다.

## 배포 흐름 다이어그램

```mermaid
flowchart LR
  dev["개발자"] --> gh["GitHub<br/>(main-v2)"]
  gh --> gha["GitHub Actions"]
  gha -->|"OIDC 인증 후 이미지 push"| ecr["Amazon ECR"]
  gha -->|"함수 이미지 갱신"| fn["Lambda"]
  gha -->|"terraform plan"| plan["plan 결과"]
  plan -.->|"사람이 확인 후 직접 실행"| apply["terraform apply"]
```

GitHub Actions 배포는 계획의 마지막 단계(intent 6)에서 만든다. 그 전까지는 수동으로 배포한다.

## 텍스트 설명 (다이어그램을 읽지 못하는 경우)

### 요청 흐름

1. 사용자 브라우저가 Vercel에서 프론트 화면을 받는다.
2. 브라우저가 같은 도메인의 `/api/...`(campus-polio.vercel.app)로 API를 호출한다. Vercel의 Next.js rewrite가 요청을 Lambda Function URL로 넘긴다. 서버 렌더링(SSR) 요청은 Vercel 서버가 Function URL로 직접 보낸다.
   - 인증은 HttpOnly 쿠키(accessToken, refreshToken, SameSite=None, Secure)로 한다. 백엔드가 쿠키 Domain을 지정하지 않으므로 쿠키는 campus-polio.vercel.app의 퍼스트파티 쿠키다.
3. Lambda(프라이빗 서브넷)가 요청을 처리한다.
4. DB가 필요하면 RDS MySQL에 연결한다. 연결 수는 Hikari maximum-pool-size 2와 예약 동시성 5로 제한한다(최대 약 10개). RDS Proxy는 쓰지 않는다.
5. S3는 게이트웨이 VPC 엔드포인트로 접근한다.
6. Google 공개키, Gmail SMTP, Claude API는 퍼블릭 서브넷의 NAT 인스턴스를 거쳐 호출한다.
7. 파일 조회는 presigned GET URL(5분)로 브라우저가 S3에서 직접 받는다. 업로드는 presigned PUT URL로 브라우저가 S3에 직접 올리고, 완료를 API로 알린다(intent 5 이후).

### 배포 흐름

1. GitHub Actions가 OIDC로 AWS에 인증한다. 장기 액세스 키를 쓰지 않는다.
2. 이미지를 빌드해 ECR에 push하고 Lambda 함수 이미지를 갱신한다.
3. 인프라 변경은 GitHub Actions가 `terraform plan`까지만 한다. `terraform apply`는 사람이 plan을 확인한 뒤 직접 실행한다.
4. Terraform은 Lambda의 `image_uri` 변경을 무시한다(`lifecycle { ignore_changes = [image_uri] }`). 이미지 갱신은 배포 파이프라인이 맡는다.

### 구성 요소

| 구성 요소 | 역할 | 값 |
|---|---|---|
| Vercel (프론트) | 화면 제공, `/api` rewrite 프록시 | `NEXT_PUBLIC_API_BASE_URL`을 Function URL로 설정 |
| AWS Budgets | 비용 알람 | 새 계정에서 가장 먼저 만든다 |
| Lambda | Spring Boot 백엔드 실행 | 컨테이너 이미지 + Lambda Web Adapter, 메모리 2048MB, 제한 시간 120초, 예약 동시성 5 |
| Lambda Function URL | API 진입점 | API Gateway는 약 30초 제한 때문에 쓰지 않는다 |
| Amazon ECR | 컨테이너 이미지 저장소 | - |
| VPC 프라이빗 서브넷 | Lambda, RDS 배치 | - |
| VPC 퍼블릭 서브넷 | NAT 인스턴스 배치 | - |
| NAT 인스턴스 | 외부 API 호출 경로, SSM 접속 및 RDS 포트 포워딩 경유지 | t4g.nano, fck-nat (NAT Gateway는 비용 때문에 쓰지 않는다), SSM 인스턴스 프로파일, 키 페어 없음 |
| `aws login` (campuspolio 프로필) | 사람의 AWS 접근 (임시 자격 증명) | AWS 관리형 IAM, IAM 액세스 키는 만들지 않는다 |
| S3 게이트웨이 VPC 엔드포인트 | S3 접근 경로 | 무료 |
| S3 버킷 | 파일 저장 | Vercel 도메인 CORS 필요 (presigned PUT용) |
| RDS MySQL | 데이터베이스 | db.t4g.micro, 스키마는 Flyway로 관리 |
| SSM Parameter Store | 비밀값 저장 | SecureString: DB 비밀번호, JWT_SECRET, CLAUDE_API_KEY, MAIL_PASSWORD 등 |

### 외부 호출

| 대상 | 용도 | 경로 |
|---|---|---|
| googleapis.com | Google ID Token 공개키 | NAT 인스턴스 |
| smtp.gmail.com:587 | 메일 발송 | NAT 인스턴스 |
| api.anthropic.com | AI 리뷰 (Claude API) | NAT 인스턴스 |
| S3 | 파일 저장, presigned URL | 게이트웨이 VPC 엔드포인트 |

앱 시작 시 STS 호출(`S3Config.checkAwsIdentity`)은 제거한다. Redis는 쓰지 않는다(사용처 검색 후 제거).

## Terraform 구조

```text
bootstrap/        상태 저장용 S3 버킷 (따로 먼저 만든다)
modules/
  network/
  database/
  storage/
  app/
```

- IaC 우선: 목표가 IaC 학습이므로 Terraform으로 할 수 있는 것은 Terraform으로 만든다(Budgets 포함). 사람의 AWS 접근은 AWS가 관리하므로 Terraform 대상이 아니다.
- Terraform provider는 `campuspolio` 프로필과 `ap-southeast-2` 리전을 쓴다. 모든 리전 리소스는 이 리전에만 만든다.
- 상태: S3 백엔드, `use_lockfile = true`. 상태 버킷은 bootstrap에서 만들고 버전 관리, 서버 측 암호화, 퍼블릭 접근 차단을 켠다.
- `*.tfstate`, `*.tfvars`는 git에 올리지 않는다.
- 적용 순서: 한 번에 모두 적용하지 않는다. bootstrap, network, database, storage 순서로 하나씩 apply하고 확인한다(network 후 Session Manager로 NAT 인스턴스 접속, database 후 포트 포워딩으로 RDS 접속). app 모듈은 intent 3(Lambda 배포)에서 만든다.
- 모듈별로 어떤 리소스를 둘지는 intent 1에서 정한다.

### 콘솔에서 하는 것 (Terraform으로 할 수 없는 최소한)

- 새로운 AWS 경험 프로젝트 생성 (완료: 계정 930848659732)
- `aws login --profile campuspolio`로 로컬 자격 증명 받기 (완료)
- 지출 한도 설정이 필요하면 AWS Settings에서 한다.

### 비밀값과 상태 파일

Terraform 상태 파일에는 리소스 값이 평문으로 남으므로 비밀값을 상태에 넣지 않는다.

- RDS 비밀번호와 SSM 파라미터 값은 상태에 저장되지 않는 write-only 인수(`password_wo`, `value_wo`)를 쓴다. Terraform 1.11 이상과 이를 지원하는 AWS provider 버전이 필요하다(적용할 때 확인).
- write-only 인수를 쓸 수 없으면 SSM 파라미터를 자리표시 값으로 만들고 `lifecycle { ignore_changes = [value] }`를 둔 뒤 실제 값은 콘솔이나 CLI로 넣는다.
- RDS `manage_master_user_password`(Secrets Manager)는 비밀 하나마다 월 요금이 있어 쓰지 않는다.

## 단계별로 갖춰지는 시점

한 번에 많이 바꾸지 않도록 Lambda는 인프라와 Flyway 다음 단계에서 올린다.

| 단계 (intent) | 이 구조에서 갖춰지는 것 |
|---|---|
| 1. Terraform 기반 인프라, Lambda 제외 (infra) | 상태 버킷(bootstrap), Budgets, VPC, 서브넷, NAT 인스턴스(SSM 인스턴스 프로파일 포함), S3 게이트웨이 엔드포인트, RDS, S3 버킷, SSM 파라미터. 모듈별로 나눠 apply하고 확인 |
| 2. Flyway 도입 (express) | `V1__init.sql` 작성(기준: `db-schema.md`), 로컬 MySQL에서 Flyway 적용과 `ddl-auto: validate` 시작 확인. AWS 없이 검증 |
| 3. Lambda 배포 (infra) | Terraform app 모듈(ECR, Lambda, Function URL, IAM 역할), Dockerfile에 Lambda Web Adapter 추가, 현재 코드 이미지로 첫 배포(새 RDS에 Flyway V1 적용), Vercel `NEXT_PUBLIC_API_BASE_URL` 전환 |
| 4. 코드 정리 (refactor) | STS 호출 제거, Redis 제거, Claude 타임아웃, Hikari 풀 축소, SQL 로그 수준 조정 |
| 5. presigned 업로드 전환 (compose) | presigned PUT 업로드와 완료 API, S3 버킷 CORS. 프론트 저장소의 `request-project-file-upload.ts` 변경도 필요하다(프론트 저장소에서 작업) |
| 6. CI/CD 전환 (infra) | GitHub Actions OIDC, ECR push, Lambda 배포, terraform plan |

## 미정 항목

- Lambda가 SSM 비밀값을 받는 방식: 배포 시 환경 변수로 넣을지, 실행 중에 NAT 인스턴스를 거쳐 조회할지. 인터페이스 VPC 엔드포인트는 비용 원칙에 따라 쓰지 않는다.
- 모듈별 리소스 배치
- Lambda Web Adapter 버전 (적용할 때 최신으로 확인)
- fck-nat AMI에 SSM 에이전트가 들어 있는지 (적용할 때 확인)
- Terraform과 AWS provider 버전 (write-only 인수 지원 여부 포함)
- Vercel rewrite 프록시의 제한 시간: AI 리뷰 처리 시간보다 짧으면 Lambda 제한 시간(120초)과 관계없이 거기서 끊긴다. 아직 확인하지 않았다.
- Function URL을 Vercel을 거치지 않고 직접 호출할 수 있는 상태(인증 없는 공개 주소)로 둘지

## 알려진 위험

- 콜드 스타트가 10초 안팎일 수 있다. 나중에 zip 배포와 SnapStart를 검토한다.
- Lambda Web Adapter readiness 체크가 실패하면 `AWS_LWA_READINESS_CHECK_PATH`를 인증 없이 열린 경로로 지정한다.
- (정정) 서드파티 쿠키 문제는 현재 구조에서 해당하지 않는다. 브라우저 요청이 Vercel rewrite를 거쳐 같은 도메인으로 가기 때문이다. 브라우저가 Function URL을 직접 부르도록 바꾸면 다시 생긴다.
