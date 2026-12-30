# CampusPolio 목표 아키텍처 (ECS Fargate)

> **상태: 목표 구조, 아직 만들지 않음 (2026-12-30, 같은 날 운영 방식 개정).**
> `fargate-migration-context.md`의 "확정한 방향"을 그림과 표로 옮긴 문서다. 결정의 근거와 세부 내용은 그 문서가 기준이다.
> 이 문서는 `architecture-lambda-target.md`(폐기)를 대체한다. 이전 EKS 구조는 `architecture-eks-legacy.md`에 있고 사용하지 않는다.
> "미정"으로 표시한 항목은 아직 결정하지 않은 것이다. 추측으로 채우지 않는다. 도메인 이름은 `<도메인>`으로 적는다.

## 개요

- 새 AWS 계정에 처음부터 만든다. 가장 먼저 AWS Budgets 알람을 만든다.
- 리전: `ap-southeast-2` (시드니). 새로운 AWS 경험 프로젝트는 연락처 주소로 리전이 정해지고 다른 리전에 리소스를 만들 수 없다. 레거시 구조는 서울(`ap-northeast-2`)이었다.
- 프론트는 Vercel(`campus-polio.vercel.app`)에 그대로 둔다. 프론트 코드는 별도 저장소 https://github.com/Tim3208/CampusPolio_FE 에 있다.
- 브라우저는 백엔드를 직접 부르지 않는다. 같은 도메인의 `/api/...`로 요청하면 Vercel의 Next.js rewrite가 `NEXT_PUBLIC_API_BASE_URL`(`https://api.<도메인>`)로 넘긴다. 이 값은 한 번만 설정한다.
- 운영 방식: Terraform을 두 층으로 나눈다. 기반 층은 항상 유지하고, 실행 층(NAT 인스턴스, ECS 서비스)은 개발할 때만 apply하고 끝나면 destroy한다. 지금은 한 달에 약 100시간 켠다. 나중에 취업 준비를 시작하면 실행 층을 계속 두어 상시 운영한다.
- 진입점은 API Gateway HTTP API와 리전 커스텀 도메인 `api.<도메인>`이다. VPC Link와 Cloud Map으로 프라이빗 서브넷의 Fargate Task에 연결한다. 로드 밸런서는 두지 않는다. 진입점과 DNS는 기반 층에 있어 바뀌지 않는다.
- DNS: `api` 서브도메인만 가비아에서 Route 53 호스팅 영역으로 위임한다. 나머지 레코드는 가비아에 있다.
- 메인 API는 Spring Boot 이미지를 ECS Fargate(ARM64, 0.5 vCPU, 1GB, Fargate Spot)에서 실행한다. 이미지는 다단계 빌드(빌드 단계 `eclipse-temurin:21-jdk-alpine`, 런타임 단계 `eclipse-temurin:21-jre-alpine`, non-root)로 만들고, arm64와 amd64를 함께 담은 멀티 아키텍처 이미지로 올린다. Trivy 검사를 통과한 이미지만 ECR에 올라간다.
- DB는 Aurora MySQL Serverless v2(최소 0 ACU 자동 일시 중지, 최대 2 ACU, TLS 필수)다.
- AI 리뷰는 비동기다. 메인 API가 SQS에 작업을 넣고, VPC 밖의 워커 Lambda(Java 21)가 Claude를 호출해 결과를 DynamoDB에 저장한다.
- 파일 업로드는 presigned PUT URL로 브라우저가 S3에 직접 올린다.
- Fargate Task와 Aurora는 VPC 프라이빗 서브넷에 둔다. 외부 API와 ECR, CloudWatch Logs, SSM, SQS는 NAT 인스턴스로, S3와 DynamoDB는 게이트웨이 VPC 엔드포인트로 나간다.
- 인프라는 Terraform으로 관리한다(HashiCorp Style Guide, AWS Prescriptive Guidance).

## 비용 원칙

- 선택지가 여럿이면 항상 비용이 가장 적은 쪽을 고른다.
- NAT가 필요하면 AWS NAT Gateway가 아니라 EC2 NAT 인스턴스(t4g.nano, fck-nat)로 구현한다. NAT 인스턴스의 퍼블릭 IPv4 주소 요금도 비용에 포함한다.
- NAT 인스턴스는 하나만 둔다(단일 장애점, 배움용이라 감수).
- 인터페이스 VPC 엔드포인트는 고정 비용이 있으므로 쓰지 않는다. S3와 DynamoDB는 무료인 게이트웨이 VPC 엔드포인트를 쓴다.
- SSM 파라미터는 무료인 Standard 등급을 쓴다.
- CloudWatch 로그 보관 기간은 짧게 둔다(예: 7일).
- Fargate Task는 자기 서브넷 경로로 ECR, CloudWatch Logs, SSM에 접근한다. 프라이빗 서브넷이므로 이 트래픽은 NAT 인스턴스를 거친다(이미지 레이어는 S3 게이트웨이 엔드포인트). 이전 Lambda 문서의 "이미지 Pull에는 NAT 비용이 들지 않는다"는 여기에 맞지 않는다.
- 시간 단위로 과금되는 것(NAT 인스턴스, 퍼블릭 IPv4, Fargate Task)은 실행 층에 두어 쓰지 않을 때 없앤다. 로드 밸런서 대신 요청당 과금인 API Gateway를 쓴다. Aurora는 자동 일시 중지로 쓰지 않을 때 컴퓨팅 요금이 없다.
- 비용을 줄이려고 보안을 낮추지 않는다. Aurora는 공개하지 않고 Task는 프라이빗 서브넷에 둔다. 워커 Lambda를 VPC 밖에 두는 것은 워커가 DB에 접근하지 않기 때문에 가능하다.
- 월 비용: 개발할 때만 약 100시간이면 월 약 17달러, 상시 운영이면 월 약 29달러와 Aurora(추정). 단가와 계산은 `fargate-migration-context.md`의 "월 비용 참고"에 있다.

## Terraform 두 층

```mermaid
flowchart TB
  subgraph foundation["기반 층 (live/foundation, 항상 유지)"]
    net["VPC, 서브넷, 라우팅 테이블<br/>S3·DynamoDB 게이트웨이 엔드포인트"]
    data["Aurora Serverless v2<br/>파일 S3 버킷, SSM 파라미터"]
    entry["Route 53 위임 영역, ACM 인증서<br/>API Gateway 커스텀 도메인, api 레코드<br/>VPC Link, Cloud Map"]
    ecsbase["ECR, ECS 클러스터, Task Definition<br/>IAM 역할, 로그 그룹"]
    review["AI 리뷰 워커<br/>SQS, DLQ, DynamoDB, 워커 Lambda"]
    budget["Budgets"]
  end
  subgraph runtime["실행 층 (live/runtime, 개발할 때만 apply)"]
    natlayer["NAT 인스턴스, 퍼블릭 IPv4<br/>프라이빗 서브넷 기본 경로"]
    svc["ECS 서비스<br/>(Fargate Task 1개)"]
  end
  runtime -.->|"기반 층 값 읽기"| foundation
```

- 기반 층에는 데이터, 로그, 인증서, DNS처럼 남아야 하는 것과 무료이거나 거의 무료인 것을 둔다. 실행 층에는 지워져도 되는 것만 둔다.
- 두 층은 루트 모듈과 state 키를 따로 둔다. 실행 층이 기반 층 값을 읽는 방법(data source 또는 원격 state)은 intent 1에서 정한다.
- Aurora, 파일 S3 버킷, Route 53 호스팅 영역에는 `prevent_destroy`를 둔다. 호스팅 영역을 다시 만들면 네임서버가 바뀌어 가비아 위임을 다시 해야 한다.
- 실행 층을 다시 apply할 때 ECS 서비스는 Task Definition 패밀리의 최신 ACTIVE 리비전을 쓴다. 그래야 CI/CD가 올린 최신 이미지로 뜬다.

텍스트 설명: 기반 층은 네트워크(VPC, 서브넷, 라우팅 테이블, 게이트웨이 엔드포인트), 데이터(Aurora, S3, SSM), 진입점(Route 53 위임 영역, ACM, API Gateway 커스텀 도메인, `api` 레코드, VPC Link, Cloud Map), 컨테이너 기반(ECR, ECS 클러스터, Task Definition, IAM 역할, 로그 그룹), AI 리뷰 워커(SQS, DLQ, DynamoDB, 워커 Lambda), Budgets로 이루어진다. 실행 층은 NAT 인스턴스와 퍼블릭 IPv4, 프라이빗 서브넷의 기본 경로, ECS 서비스로 이루어지고, 기반 층의 값을 읽어 연결한다.

## 접근 방식 (액세스 키 없음)

- EC2(NAT 인스턴스) 접속은 SSM Session Manager만 쓴다. SSH 키 페어 없음, 보안 그룹 22번 인바운드 없음
- NAT 인스턴스에 `AmazonSSMManagedInstanceCore` 정책의 인스턴스 프로파일을 연결한다. SSM 연결은 퍼블릭 서브넷에서 인터넷으로 하므로 SSM용 인터페이스 VPC 엔드포인트는 만들지 않는다.
- IAM 액세스 키는 만들지 않는다. 새로운 AWS 경험 프로젝트라 사람의 접근 권한은 AWS가 관리하고, 작성자는 `aws login --profile campuspolio`의 임시 자격 증명을 쓴다. 로컬 Terraform도 이 프로필로 실행한다. IAM Identity Center는 쓰지 않는다(혼자 사용).
- GitHub Actions는 OIDC로 인증한다.
- Aurora 접속은 SSM 포트 포워딩(`AWS-StartPortForwardingSessionToRemoteHost`)으로 NAT 인스턴스를 거친다. NAT 인스턴스가 실행 층에 있으므로 실행 층이 떠 있어야 한다. 접속 대상은 클러스터 엔드포인트이고, 접속하면 DB가 깨어난다. 배스천 서버 없음, Aurora 비공개
- 세션 기록 저장은 비용이 있으므로 필요할 때만 켠다.

```mermaid
flowchart LR
  person["개발자"] -->|"aws login (임시 자격 증명)"| login["AWS 로그인<br/>(campuspolio 프로필)"]
  person -->|"Session Manager"| ssmsvc["AWS SSM"]
  ssmsvc --> natinst["NAT 인스턴스 (실행 층)<br/>(SSM 에이전트, 인스턴스 프로파일)"]
  natinst -->|"포트 포워딩 3306 (TLS)"| auroradb[("Aurora MySQL<br/>클러스터 엔드포인트")]
```

## 요청 흐름 다이어그램

```mermaid
flowchart LR
  user["사용자<br/>(웹 브라우저)"]
  vercel["Vercel 프론트<br/>campus-polio.vercel.app"]
  gabia["가비아 DNS<br/>(api NS 위임)"]
  r53["Route 53<br/>api.도메인 호스팅 영역"]
  apigw["API Gateway HTTP API<br/>커스텀 도메인 api.도메인<br/>(ACM 인증서)"]

  user -->|"화면 로드, /api 요청 (같은 도메인 쿠키)"| vercel
  vercel -.->|"이름 조회"| gabia
  gabia -.->|"위임"| r53
  vercel -->|"rewrite 및 SSR 요청 (HTTPS)"| apigw

  subgraph aws["AWS 새 계정 (ap-southeast-2)"]
    subgraph vpc["VPC"]
      subgraph pub["Public Subnet"]
        nat["NAT 인스턴스 (실행 층)<br/>(t4g.nano, fck-nat)"]
      end
      subgraph priv["Private Subnet"]
        vpclink["VPC Link"]
        app["ECS Fargate Task (실행 층)<br/>Spring Boot (ARM64, 0.5 vCPU, 1GB, Spot)"]
        aurora[("Aurora MySQL Serverless v2<br/>0 ~ 2 ACU, 자동 일시 중지")]
      end
      s3ep["S3 게이트웨이<br/>VPC 엔드포인트"]
      ddbep["DynamoDB 게이트웨이<br/>VPC 엔드포인트"]
    end
    cloudmap["Cloud Map<br/>(서비스 디스커버리)"]
    s3["S3 버킷<br/>(파일 저장)"]
    ddb[("DynamoDB<br/>(리뷰 결과)")]
    sqs["SQS 리뷰 큐"]
    ecr["Amazon ECR<br/>(컨테이너 이미지)"]
    ssm["SSM Parameter Store<br/>(SecureString)"]
    logs["CloudWatch Logs"]
  end

  ext["외부 API<br/>googleapis.com<br/>smtp.gmail.com:587"]

  apigw --> vpclink --> app
  cloudmap -.->|"Task 주소 (SRV)"| vpclink
  app -->|"TLS, 유휴 연결 없음"| aurora
  app --> s3ep --> s3
  app --> ddbep --> ddb
  app --> nat
  nat --> ext
  nat --> sqs
  ecr -.->|"이미지 (NAT, 레이어는 S3 엔드포인트)"| app
  ssm -.->|"비밀값 (NAT)"| app
  app -.->|"로그 (NAT)"| logs
  user -->|"presigned GET / PUT"| s3
```

실선은 요청과 데이터 흐름, 점선은 이름 조회와 Task가 실행에 필요한 이미지, 비밀값, 주소를 받거나 로그를 보내는 흐름이다. "(실행 층)"으로 표시한 것은 개발할 때만 있다.

## AI 리뷰 비동기 흐름 다이어그램

```mermaid
flowchart LR
  fe["프론트<br/>(Vercel 경유)"]
  api["메인 API<br/>(ECS Fargate)"]
  ddb[("DynamoDB<br/>키: reviewId")]
  sqs["SQS 리뷰 큐"]
  dlq["DLQ<br/>(실패한 작업)"]
  worker["워커 Lambda<br/>Java 21, VPC 밖"]
  s3["S3 버킷<br/>(리뷰용 코드)"]
  claude["Claude API<br/>api.anthropic.com"]
  ssm["SSM Parameter Store<br/>(CLAUDE_API_KEY)"]

  fe -->|"(1) 리뷰 요청"| api
  api -->|"(2) 대기 상태로 저장"| ddb
  api -->|"(3) 작업 전송 (S3 키 포함)"| sqs
  api -->|"(4) 202 + reviewId"| fe
  sqs -->|"(5) 메시지 전달"| worker
  sqs -.->|"재시도 초과"| dlq
  ssm -.->|"시작할 때 키 조회"| worker
  worker -->|"(6) 코드 읽기"| s3
  worker -->|"(7) 리뷰 생성"| claude
  worker -->|"(8) 결과 또는 실패 사유 저장"| ddb
  fe -->|"(9) 결과 조회 (폴링)"| api
  api -->|"(10) 주인 확인 후 조회"| ddb
```

## 배포 흐름 다이어그램

```mermaid
flowchart LR
  dev["개발자"] --> gh["GitHub<br/>(main-v2)"]
  gh --> gha["GitHub Actions"]
  gha -->|"Terraform 검사 (fmt, validate, TFLint, trivy config)"| tfcheck["검사 결과"]
  gha -->|"멀티 아키텍처 빌드 (arm64, amd64)"| img["이미지"]
  img -->|"플랫폼별 Trivy 검사"| trivy["Trivy<br/>고칠 수 있는 CRITICAL·HIGH면 실패"]
  trivy -.->|"전체 결과 SARIF"| sec["GitHub Security 탭"]
  trivy -->|"통과한 이미지만 OIDC 인증 후 push"| ecr["Amazon ECR"]
  gha -->|"새 Task Definition 리비전 등록"| taskdef["Task Definition"]
  gha -->|"실행 층이 떠 있으면 배포"| ecs["ECS 서비스"]
  gha -->|"워커 코드 갱신"| worker["워커 Lambda"]
  gha -->|"terraform plan"| plan["plan 결과"]
  plan -.->|"사람이 확인 후 직접 실행"| apply["terraform apply / destroy"]
```

GitHub Actions 배포는 계획의 마지막 단계(intent 9)에서 만든다. 그 전까지는 수동으로 배포한다.

## 텍스트 설명 (다이어그램을 읽지 못하는 경우)

### 요청 흐름

1. 사용자 브라우저가 Vercel에서 프론트 화면을 받는다.
2. 브라우저가 같은 도메인의 `/api/...`(campus-polio.vercel.app)로 API를 호출한다. Vercel의 Next.js rewrite가 요청을 `https://api.<도메인>`으로 넘긴다. 서버 렌더링(SSR) 요청은 Vercel 서버가 그 주소로 직접 보낸다.
   - 인증은 HttpOnly 쿠키(accessToken, refreshToken, SameSite=None, Secure)로 한다. 백엔드가 쿠키 Domain을 지정하지 않으므로 쿠키는 campus-polio.vercel.app의 퍼스트파티 쿠키다.
   - `api.<도메인>`의 이름 조회는 가비아 DNS에서 Route 53 위임 영역으로 넘어가고, 별칭 레코드가 API Gateway 커스텀 도메인을 가리킨다. 이 레코드는 기반 층에 있어 바뀌지 않는다.
   - API Gateway 제한: 요청 본문 10MB, 제한 시간 30초(늘릴 수 없음)
3. API Gateway가 VPC Link로 요청을 넘긴다. VPC Link는 Cloud Map에 SRV 레코드로 등록된 Fargate Task의 주소와 포트를 찾는다. 실행 층이 없으면 등록된 Task가 없어 503을 응답한다.
4. Fargate Task(프라이빗 서브넷)가 요청을 처리한다.
5. DB가 필요하면 Aurora에 TLS로 연결한다. Hikari는 `minimum-idle: 0`이라 요청이 없으면 유휴 연결이 닫히고, 연결이 없는 상태가 300초 이어지면 Aurora가 멈춘다. 서버 쪽 `wait_timeout`도 짧게 두어 놓친 유휴 연결을 끊는다. 멈춘 Aurora는 보통 약 15초 뒤 연결을 받는다.
6. S3와 DynamoDB는 게이트웨이 VPC 엔드포인트로 접근한다.
7. Google 공개키, Gmail SMTP, SQS는 퍼블릭 서브넷의 NAT 인스턴스를 거쳐 호출한다. Task가 시작할 때 받는 이미지(ECR API), 비밀값(SSM), 로그 전송(CloudWatch Logs)도 NAT를 거친다. 이미지 레이어는 S3 게이트웨이 엔드포인트로 받는다.
8. 파일 조회는 presigned GET URL(5분)로 브라우저가 S3에서 직접 받는다. 업로드는 presigned PUT URL로 브라우저가 S3에 직접 올리고, 완료를 API로 알린다(intent 8 이후, 10MB 제한 때문에 필수).

### AI 리뷰 비동기 흐름 (intent 7 이후)

1. 프론트가 리뷰를 요청하면 메인 API가 권한과 코드 파일 목록을 확인한다.
2. 메인 API가 리뷰 작업을 DynamoDB에 대기 상태로 저장한다(reviewId, userId, projectId).
3. 메인 API가 SQS에 작업을 보낸다. 워커는 Aurora에 접근할 수 없으므로 메시지에 코드 파일의 S3 키와 원래 파일 이름을 모두 담는다.
4. 메인 API가 202와 reviewId를 응답한다.
5. SQS가 워커 Lambda에 메시지를 전달한다. 워커는 VPC 밖에 있어 NAT 없이 인터넷과 AWS 서비스에 접근한다. 같은 메시지가 두 번 올 수 있으므로 DynamoDB 조건부 갱신으로 한 번만 처리한다.
6. 워커가 S3에서 코드를 읽는다.
7. 워커가 Claude API를 호출한다. API 키는 시작할 때 SSM에서 읽는다.
8. 워커가 결과나 실패 사유(지금의 `PROJECT_REVIEW_*` 오류 코드)를 DynamoDB에 저장한다. 재시도 횟수를 넘은 메시지는 DLQ로 간다.
9. 프론트가 reviewId로 결과를 폴링한다.
10. 메인 API는 요청한 사용자가 그 리뷰의 주인인지 확인한 뒤 DynamoDB에서 결과를 돌려준다.

### 배포 흐름

1. GitHub Actions가 OIDC로 AWS에 인증한다. 장기 액세스 키를 쓰지 않는다. 서드파티 액션은 커밋 SHA로 고정한다.
2. Terraform 코드를 검사한다(`terraform fmt -check`, `terraform validate`, TFLint, `trivy config`). Dockerfile도 `trivy config`로 검사한다.
3. 멀티 아키텍처 이미지(arm64, amd64)를 빌드한다. 빌드 단계는 러너 CPU에서 네이티브로 돌고, 런타임 단계는 파일만 복사한다.
4. 플랫폼마다 Trivy로 검사한다. 고칠 수 있는 CRITICAL·HIGH가 있으면 실패하고(`--ignore-unfixed --exit-code 1`), 고칠 수 없는 것까지 포함한 전체 결과는 SARIF로 GitHub Security 탭에 올린다. 예외는 `.trivyignore`에 사유와 다시 볼 날짜와 함께 적는다.
5. 검사를 통과한 이미지만 ECR에 push하고 새 Task Definition 리비전을 등록한다.
6. 실행 층이 떠 있으면 ECS 서비스를 새 리비전으로 배포한다. 떠 있지 않으면 다음에 실행 층을 apply할 때 최신 리비전으로 뜬다.
7. 워커 Lambda 코드를 갱신한다.
8. 인프라 변경은 GitHub Actions가 `terraform plan`까지만 한다. `terraform apply`와 `destroy`는 사람이 plan을 확인한 뒤 직접 실행한다.

### 운영: 켜고 끄기

1. 켜기: `live/runtime`에서 plan을 확인하고 apply한다. NAT 인스턴스와 기본 경로, ECS 서비스가 생기고 Task가 Cloud Map에 등록된다. 약 5분(추정).
2. 끄기: `live/runtime`에서 destroy한다. Task가 없어져 DB 연결도 사라지고 Aurora가 300초 뒤 멈춘다.
3. 꺼져 있는 동안 계속 나가는 비용: Route 53 호스팅 영역, Aurora 스토리지, ECR 이미지 저장, CloudWatch 로그 저장, S3 저장
4. 꺼져 있는 동안 사이트 화면은 Vercel에서 열리지만 API는 503으로 응답한다.
5. 실수할 수 있는 곳: 기반 층 디렉터리에서 destroy를 실행함(`prevent_destroy`와 디렉터리 분리로 막는다), 끄는 것을 잊음(Budgets 알람으로 알아챈다)

### 구성 요소

| 구성 요소 | 층 | 역할 | 값 |
|---|---|---|---|
| Vercel (프론트) | - | 화면 제공, `/api` rewrite 프록시 | `NEXT_PUBLIC_API_BASE_URL`을 `https://api.<도메인>`으로 한 번 설정 |
| 가비아 DNS | - | 도메인 DNS | `api`만 Route 53 네임서버로 NS 위임(콘솔에서 한 번) |
| AWS Budgets | 기반 | 비용 알람 | 새 계정에서 가장 먼저 만든다 |
| Route 53 공개 호스팅 영역 | 기반 | `api.<도메인>` DNS | 월 0.50달러(추정), `prevent_destroy` |
| ACM 인증서 | 기반 | `api.<도메인>` HTTPS | `ap-southeast-2`, DNS 검증 |
| API Gateway HTTP API | 기반 | API 진입점 | 리전 커스텀 도메인, 요청 100만 건당 1.29달러, 본문 10MB, 제한 시간 30초, 직접 호출 허용(앱 인증으로 보호) |
| VPC Link (V2) | 기반 | API Gateway에서 프라이빗 서브넷으로 가는 경로 | - |
| AWS Cloud Map | 기반 | Task 주소 찾기 | ECS 서비스가 SRV 레코드로 등록 |
| ECS 클러스터, Task Definition, IAM 역할, 로그 그룹 | 기반 | 컨테이너 실행 기반 | Task Definition은 CI/CD가 리비전을 올린다 |
| ECS 서비스 (Fargate) | 실행 | Spring Boot 메인 API 실행 | ARM64, 0.5 vCPU, 1GB, Fargate Spot, Task 1개, 최신 Task Definition 리비전 사용 |
| Amazon ECR | 기반 | 컨테이너 이미지 저장소 | 멀티 아키텍처 이미지(arm64, amd64), Trivy 검사를 통과한 이미지만 push |
| VPC, 서브넷, 라우팅 테이블 | 기반 | 네트워크 | 프라이빗 서브넷에 Task, Aurora, VPC Link |
| NAT 인스턴스와 기본 경로 | 실행 | 외부 API, ECR, CloudWatch Logs, SSM, SQS 경로, SSM 접속 및 Aurora 포트 포워딩 경유지 | t4g.nano, fck-nat (NAT Gateway는 비용 때문에 쓰지 않는다), SSM 인스턴스 프로파일, 키 페어 없음 |
| `aws login` (campuspolio 프로필) | - | 사람의 AWS 접근 (임시 자격 증명) | AWS 관리형 IAM, IAM 액세스 키는 만들지 않는다 |
| S3 게이트웨이 VPC 엔드포인트 | 기반 | S3 접근 경로(ECR 이미지 레이어 포함) | 무료 |
| DynamoDB 게이트웨이 VPC 엔드포인트 | 기반 | DynamoDB 접근 경로 | 무료 |
| S3 버킷 | 기반 | 파일 저장 | Vercel 도메인 CORS 필요 (presigned PUT용), `prevent_destroy` |
| Aurora MySQL Serverless v2 | 기반 | 데이터베이스 | 최소 0 ACU(자동 일시 중지), 최대 2 ACU, 대기 300초, Standard 스토리지, writer 하나, `wait_timeout` 짧게, `require_secure_transport` 켬, `prevent_destroy`, 스키마는 Flyway로 관리 |
| SQS 리뷰 큐와 DLQ | 기반 | AI 리뷰 작업 전달 | intent 7에서 만든다 |
| 워커 Lambda | 기반 | AI 리뷰 처리(Claude 호출) | Java 21 일반 핸들러, VPC 밖, intent 7에서 만든다 |
| DynamoDB | 기반 | AI 리뷰 상태와 결과 | 키 reviewId, userId와 projectId 함께 저장, intent 7에서 만든다 |
| SSM Parameter Store | 기반 | 비밀값 저장 | SecureString: DB 비밀번호, JWT_SECRET, CLAUDE_API_KEY, MAIL_PASSWORD 등. 메인 API는 Task Definition `secrets`로 주입 |
| CloudWatch Logs | 기반 | Task와 워커 로그 | 보관 기간 짧게(예: 7일) |

### 외부 호출

| 호출하는 쪽 | 대상 | 용도 | 경로 |
|---|---|---|---|
| 메인 API | googleapis.com | Google ID Token 공개키 | NAT 인스턴스 |
| 메인 API | smtp.gmail.com:587 | 메일 발송 | NAT 인스턴스 |
| 메인 API | SQS | 리뷰 작업 전송 | NAT 인스턴스 (게이트웨이 엔드포인트 없음) |
| 메인 API | S3 | 파일 저장, presigned URL | 게이트웨이 VPC 엔드포인트 |
| 메인 API | DynamoDB | 리뷰 작업 저장과 조회 | 게이트웨이 VPC 엔드포인트 |
| Task 시작 | ECR, SSM, CloudWatch Logs | 이미지, 비밀값, 로그 | NAT 인스턴스 (이미지 레이어는 S3 게이트웨이 엔드포인트) |
| 워커 Lambda | api.anthropic.com | AI 리뷰 (Claude API) | VPC 밖, 인터넷 직접 |
| 워커 Lambda | S3, DynamoDB, SSM | 코드 읽기, 결과 저장, API 키 조회 | VPC 밖, AWS 서비스 직접 |

앱 시작 시 STS 호출(`S3Config.checkAwsIdentity`)은 제거한다. Redis는 쓰지 않는다(사용처 검색 후 제거).

## Terraform 구조

```text
bootstrap/          상태 저장용 S3 버킷 (따로 먼저 만든다)
live/
  foundation/       기반 층 루트 모듈 (항상 유지)
  runtime/          실행 층 루트 모듈 (개발할 때만 apply)
modules/
  network/          VPC, 서브넷, 라우팅 테이블, S3·DynamoDB 게이트웨이 엔드포인트
  nat-instance/     NAT 인스턴스, 퍼블릭 IPv4, 프라이빗 서브넷 기본 경로
  database/         Aurora 클러스터, Serverless v2 인스턴스, 파라미터 그룹, 서브넷 그룹
  storage/          파일 S3 버킷, ECR
  dns-cert/         Route 53 위임 호스팅 영역, ACM 인증서와 DNS 검증
  api-entry/        API Gateway HTTP API, 커스텀 도메인, api 레코드, VPC Link, Cloud Map
  ecs-service/      ECS 클러스터·Task Definition·IAM 역할·로그 그룹(기반 층), ECS 서비스(실행 층)
  review-worker/    SQS, DLQ, DynamoDB, 워커 Lambda
```

- 위 모듈 이름과 안의 리소스는 예상 배치다. 최종 배치는 각 intent에서 정한다. `ecs-service`처럼 두 층에 걸치는 것은 모듈을 둘로 나눌지 intent 6에서 정한다.
- 작성 기준: HashiCorp Style Guide와 AWS Prescriptive Guidance(Terraform AWS Provider best practices). 세부 내용은 `fargate-migration-context.md`의 "Terraform 작성 기준"에 있다.
  - 기능 단위 모듈, 루트 모듈이 모듈을 연결, 출력은 리소스 속성에서 만든다, `depends_on`은 숨은 의존성에만 주석과 함께 쓴다.
  - 모듈은 모두 직접 작성한다(공개 모듈을 쓰지 않는다).
  - 모듈마다 `main.tf`, `variables.tf`, `outputs.tf`, `versions.tf`, README. provider와 backend는 루트 모듈에만 둔다.
  - `required_version` 1.11 이상, AWS provider `~>` 고정, `.terraform.lock.hcl` 커밋(Windows와 Linux 해시)
  - 변수는 type, description, validation, 필요하면 `sensitive`. `*.tfvars.example`만 커밋한다.
  - provider `default_tags`(Project, Environment, ManagedBy, Layer), 리소스에는 Name만
  - snake_case, `for_each`, 계정 ID·ARN·AMI ID는 data source, IAM은 `aws_iam_policy_document`
  - 검사: `terraform fmt -check`, `terraform validate`, TFLint(AWS 규칙 플러그인), `trivy config`. intent 1부터 로컬, intent 9부터 CI(PR)
- IaC 우선: 목표가 IaC 학습이므로 Terraform으로 할 수 있는 것은 Terraform으로 만든다(Budgets 포함). 사람의 AWS 접근은 AWS가 관리하므로 Terraform 대상이 아니다.
- Terraform provider는 `campuspolio` 프로필과 `ap-southeast-2` 리전을 쓴다. 모든 리전 리소스는 이 리전에만 만든다.
- 상태: S3 백엔드, `use_lockfile = true`. 상태 버킷은 bootstrap에서 만들고 버전 관리, 서버 측 암호화, 퍼블릭 접근 차단을 켠다. 기반 층과 실행 층은 state 키를 따로 둔다.
- `*.tfstate`, `*.tfvars`는 git에 올리지 않는다.
- 적용 순서: 한 번에 모두 적용하지 않는다. intent마다 필요한 모듈을 하나씩 apply하고 확인한다(network 후 실행 층 NAT를 apply해 Session Manager 접속, database 후 포트 포워딩으로 Aurora 접속).
- database 모듈: `aws_rds_cluster`(engine `aurora-mysql`, Serverless v2 스케일링 설정 최소 0, 최대 2, 대기 300초, Standard 스토리지), `aws_rds_cluster_instance`(인스턴스 클래스 `db.serverless`), 클러스터 파라미터 그룹(`wait_timeout`, `require_secure_transport`). 정확한 엔진 버전과 provider 지원은 적용할 때 확인한다.

### 콘솔에서 하는 것 (Terraform으로 할 수 없는 최소한)

- 새로운 AWS 경험 프로젝트 생성 (완료: 계정 930848659732)
- `aws login --profile campuspolio`로 로컬 자격 증명 받기 (완료)
- 가비아 DNS 관리에서 `api` NS 레코드 4개 입력 (intent 5, 한 번)
- 지출 한도 설정이 필요하면 AWS Settings에서 한다.

### 비밀값과 상태 파일

Terraform 상태 파일에는 리소스 값이 평문으로 남으므로 비밀값을 상태에 넣지 않는다.

- Aurora 마스터 비밀번호와 SSM 파라미터 값은 상태에 저장되지 않는 write-only 인수를 쓴다. Terraform 1.11 이상과 이를 지원하는 AWS provider 버전이 필요하다(적용할 때 확인).
- write-only 인수를 쓸 수 없으면 SSM 파라미터를 자리표시 값으로 만들고 `lifecycle { ignore_changes = [value] }`를 둔 뒤 실제 값은 콘솔이나 CLI로 넣는다.
- `manage_master_user_password`(Secrets Manager)는 비밀 하나마다 월 요금이 있어 쓰지 않는다.
- 메인 API는 Task Definition의 `secrets`로 SSM 파라미터를 받는다. Task 실행 역할에 `ssm:GetParameters`(기본 키가 아닌 KMS 키면 `kms:Decrypt`도)를 준다.
- 워커 Lambda의 `CLAUDE_API_KEY`는 Terraform 환경 변수로 넣지 않고 워커가 시작할 때 SSM에서 읽는다.

## 단계별로 갖춰지는 시점

한 번에 많이 바꾸지 않도록 기반 층, Flyway, 코드 정리, 진입점을 먼저 갖추고 Fargate를 올린다.

| 단계 (intent) | 이 구조에서 갖춰지는 것 |
|---|---|
| 1. 기반 층 1 (infra) | 상태 버킷(bootstrap), Budgets, VPC, 서브넷, 라우팅 테이블, S3·DynamoDB 게이트웨이 엔드포인트, 파일 S3 버킷, ECR, SSM 파라미터. 실행 층 뼈대(NAT 인스턴스와 기본 경로). Terraform 작성 기준과 로컬 검사(fmt, validate, TFLint, `trivy config`) 적용. Session Manager 접속과 실행 층 apply·destroy 확인 |
| 2. 기반 층 2 (infra) | Aurora Serverless v2(최소 0, 최대 2 ACU, 대기 300초, `wait_timeout`, TLS 필수). 포트 포워딩 접속과 일시 중지 이벤트 확인 |
| 3. Flyway 도입 (express) | `V1__init.sql` 작성(기준: `db-schema.md`), 로컬 MySQL 8.0에서 Flyway 적용과 `ddl-auto: validate` 시작 확인. AWS 없이 검증 |
| 4. 코드 정리 (refactor) | Redis와 STS 제거, S3 리전 설정화, DB TLS, Hikari를 Aurora 일시 중지 기준으로 변경, DB를 건드리지 않는 헬스 체크 경로, graceful shutdown, SQL 로그 수준, 운영 Swagger |
| 5. 진입점과 DNS (infra) | Route 53 위임 호스팅 영역, 가비아 NS 위임, ACM 인증서, API Gateway HTTP API 커스텀 도메인, VPC Link, Cloud Map. `https://api.<도메인>`이 503으로 응답하는지 확인 |
| 6. Fargate 배포 (infra) | Dockerfile 다단계 빌드와 `.dockerignore`, 로컬 멀티 아키텍처 빌드와 Trivy 검사, ECS 클러스터·Task Definition·IAM 역할·로그 그룹(기반 층), ECS 서비스(실행 층), 검사를 통과한 이미지로 첫 배포(새 Aurora에 Flyway V1 적용), Vercel `NEXT_PUBLIC_API_BASE_URL` 설정 |
| 7. AI 리뷰 비동기 전환 (compose) | SQS와 DLQ, DynamoDB, 워커 Lambda, 메인 API 202와 조회 API, Claude 타임아웃. 프론트 저장소의 폴링 변경도 필요하다(프론트 저장소에서 작업) |
| 8. presigned 업로드 전환 (compose) | presigned PUT 업로드와 완료 API, S3 버킷 CORS. 프론트 저장소의 `request-project-file-upload.ts` 변경도 필요하다(프론트 저장소에서 작업) |
| 9. CI/CD 전환 (infra) | GitHub Actions OIDC, Terraform 검사와 terraform plan(PR), 멀티 아키텍처 이미지 빌드, 플랫폼별 Trivy 검사(실패 기준과 SARIF 보고서), 통과한 이미지만 ECR push, Task Definition 등록, ECS 배포, 워커 Lambda 코드 갱신 |
| 나중. 상시 운영 전환 (compose) | Spot 유지 여부, Aurora와 RDS 비교, 봇 요청 대응, 연결 대상을 Lambda로 바꿀지 정한 뒤 실행 층을 계속 둔다 |

intent 6부터 7, 8까지는 API Gateway 제한 때문에 동기 AI 리뷰가 30초를 넘으면 실패하고, 10MB를 넘는 업로드가 실패한다. intent 7과 8의 순서는 바꿀 수 있다.

## 미정 항목

- 실행 층이 기반 층 값을 읽는 방법(data source 또는 원격 state), 켜고 끄는 명령을 스크립트로 묶을지 (intent 1)
- 모듈별 최종 리소스 배치, 두 층에 걸치는 모듈을 나눌지 (각 intent)
- Hikari 최종 값, 운영 Swagger 공개 여부 (intent 4)
- SQS 최대 수신 횟수, 워커 제한 시간, 가시성 제한 시간 (intent 7)
- 꺼져 있을 때 프론트 안내 (프론트 저장소)
- 상시 운영으로 바꿀 때 다시 정할 것 (`fargate-migration-context.md`)
- 멀티 플랫폼 이미지를 push 전에 플랫폼별로 검사하는 방법(OCI 아카이브 등) (intent 9)
- Alpine 런타임 이미지의 컨테이너 헬스 체크 도구 (intent 4)
- 적용할 때 확인: GitHub ARM 러너와 SARIF 코드 스캐닝의 공개 저장소 무료 여부, 0 ACU를 지원하는 Aurora MySQL 엔진 버전, Terraform과 AWS provider 버전(write-only 인수와 Serverless v2 0 ACU 설정 지원 포함), Fargate Spot 가격, Cloud Map 네임스페이스와 VPC Link 요금, 가비아 서브도메인 NS 레코드 지원, fck-nat AMI의 SSM 에이전트
