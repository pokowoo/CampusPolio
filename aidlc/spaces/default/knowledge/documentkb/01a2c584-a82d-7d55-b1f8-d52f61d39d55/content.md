# CampusPolio 목표 아키텍처 (ECS Fargate)

> **상태: 목표 구조, 아직 만들지 않음 (2026-12-30).**
> `fargate-migration-context.md`의 "확정한 방향"을 그림과 표로 옮긴 문서다. 결정의 근거와 세부 내용은 그 문서가 기준이다.
> 이 문서는 `architecture-lambda-target.md`(폐기)를 대체한다. 이전 EKS 구조는 `architecture-eks-legacy.md`에 있고 사용하지 않는다.
> "미정"으로 표시한 항목은 아직 결정하지 않은 것이다. 추측으로 채우지 않는다.

## 개요

- 새 AWS 계정에 처음부터 만든다. 가장 먼저 AWS Budgets 알람을 만든다.
- 리전: `ap-southeast-2` (시드니). 새 AWS 계정의 무료 크레딧(100달러)을 쓰려면 이 리전을 써야 해서 골랐다. 레거시 구조는 서울(`ap-northeast-2`)이었다.
- 프론트는 Vercel(`campus-polio.vercel.app`)에 그대로 둔다. 프론트 코드는 별도 저장소 https://github.com/Tim3208/CampusPolio_FE 에 있다.
- 브라우저는 진입점을 직접 부르지 않는다. 같은 도메인의 `/api/...`로 요청하면 Vercel의 Next.js rewrite가 `NEXT_PUBLIC_API_BASE_URL`(API Gateway 주소)로 넘긴다.
- 진입점은 API Gateway HTTP API다. VPC Link와 Cloud Map으로 프라이빗 서브넷의 Fargate Task에 연결한다. 로드 밸런서는 두지 않는다.
- 메인 API는 지금 Dockerfile의 Spring Boot 이미지를 ECS Fargate(ARM64, 0.5 vCPU, 1GB, Fargate Spot)에서 실행한다. 데모가 없을 때 Task 수를 0으로 내린다.
- DB는 Aurora MySQL Serverless v2(최소 0 ACU 자동 일시 중지, 최대 2 ACU)다.
- AI 리뷰는 비동기다. 메인 API가 SQS에 작업을 넣고, VPC 밖의 워커 Lambda(Java 21)가 Claude를 호출해 결과를 DynamoDB에 저장한다.
- Fargate Task와 Aurora는 VPC 프라이빗 서브넷에 둔다. 외부 API와 ECR, CloudWatch Logs, SSM, SQS는 NAT 인스턴스로, S3와 DynamoDB는 게이트웨이 VPC 엔드포인트로 나간다.
- 인프라는 Terraform으로 관리한다.

## 비용 원칙

- 선택지가 여럿이면 항상 비용이 가장 적은 쪽을 고른다.
- NAT가 필요하면 AWS NAT Gateway가 아니라 EC2 NAT 인스턴스(t4g.nano, fck-nat)로 구현한다. NAT 인스턴스의 퍼블릭 IPv4 주소 요금도 비용에 포함한다.
- NAT 인스턴스는 하나만 둔다(단일 장애점, 배움용이라 감수).
- 인터페이스 VPC 엔드포인트는 고정 비용이 있으므로 쓰지 않는다. S3와 DynamoDB는 무료인 게이트웨이 VPC 엔드포인트를 쓴다.
- SSM 파라미터는 무료인 Standard 등급을 쓴다.
- CloudWatch 로그 보관 기간은 짧게 둔다(예: 7일).
- Fargate Task는 자기 서브넷 경로로 ECR, CloudWatch Logs, SSM에 접근한다. 프라이빗 서브넷이므로 이 트래픽은 NAT 인스턴스를 거친다(이미지 레이어는 S3 게이트웨이 엔드포인트). 이전 Lambda 문서의 "이미지 Pull에는 NAT 비용이 들지 않는다"는 여기에 맞지 않는다.
- 쓰지 않을 때 비용을 줄인다: 로드 밸런서 대신 API Gateway(요청당 과금), 데모가 없을 때 Task 0개, Aurora 자동 일시 중지
- 비용을 줄이려고 보안을 낮추지 않는다. Aurora는 공개하지 않는다. 워커 Lambda를 VPC 밖에 두는 것은 워커가 DB에 접근하지 않기 때문에 가능하다.
- 월 비용 참고 표는 `fargate-migration-context.md`의 "월 비용 참고"에 있다.

## 접근 방식 (액세스 키 없음)

- EC2(NAT 인스턴스) 접속은 SSM Session Manager만 쓴다. SSH 키 페어 없음, 보안 그룹 22번 인바운드 없음
- NAT 인스턴스에 `AmazonSSMManagedInstanceCore` 정책의 인스턴스 프로파일을 연결한다. SSM 연결은 퍼블릭 서브넷에서 인터넷으로 하므로 SSM용 인터페이스 VPC 엔드포인트는 만들지 않는다.
- IAM 액세스 키는 만들지 않는다. 새로운 AWS 경험 프로젝트라 사람의 접근 권한은 AWS가 관리하고, 작성자는 `aws login --profile campuspolio`의 임시 자격 증명을 쓴다. 로컬 Terraform도 이 프로필로 실행한다. IAM Identity Center는 쓰지 않는다(혼자 사용).
- GitHub Actions는 OIDC로 인증한다.
- Aurora 접속은 SSM 포트 포워딩(`AWS-StartPortForwardingSessionToRemoteHost`)으로 NAT 인스턴스를 거친다. 접속 대상은 클러스터 엔드포인트이고, 접속하면 DB가 깨어난다. 배스천 서버 없음, Aurora 비공개
- 세션 기록 저장은 비용이 있으므로 필요할 때만 켠다.

```mermaid
flowchart LR
  person["개발자"] -->|"aws login (임시 자격 증명)"| login["AWS 로그인<br/>(campuspolio 프로필)"]
  person -->|"Session Manager"| ssmsvc["AWS SSM"]
  ssmsvc --> natinst["NAT 인스턴스<br/>(SSM 에이전트, 인스턴스 프로파일)"]
  natinst -->|"포트 포워딩 3306"| auroradb[("Aurora MySQL<br/>클러스터 엔드포인트")]
```

## 요청 흐름 다이어그램

```mermaid
flowchart LR
  user["사용자<br/>(웹 브라우저)"]
  vercel["Vercel 프론트<br/>campus-polio.vercel.app"]
  apigw["API Gateway HTTP API<br/>(execute-api HTTPS 주소)"]

  user -->|"화면 로드, /api 요청 (같은 도메인 쿠키)"| vercel
  vercel -->|"rewrite 및 SSR 요청"| apigw

  subgraph aws["AWS 새 계정 (ap-southeast-2)"]
    subgraph vpc["VPC"]
      subgraph pub["Public Subnet"]
        nat["NAT 인스턴스<br/>(t4g.nano, fck-nat)"]
      end
      subgraph priv["Private Subnet"]
        vpclink["VPC Link"]
        app["ECS Fargate Task<br/>Spring Boot (ARM64, 0.5 vCPU, 1GB, Spot)"]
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
  app -->|"Hikari, 유휴 연결 없음"| aurora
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

실선은 요청과 데이터 흐름, 점선은 Task가 실행에 필요한 이미지, 비밀값, 주소를 받거나 로그를 보내는 흐름이다.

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
  gha -->|"OIDC 인증 후 ARM64 이미지 push"| ecr["Amazon ECR"]
  gha -->|"새 Task Definition으로 배포"| ecs["ECS 서비스"]
  gha -->|"워커 코드 갱신"| worker["워커 Lambda"]
  gha -->|"terraform plan"| plan["plan 결과"]
  plan -.->|"사람이 확인 후 직접 실행"| apply["terraform apply"]
```

GitHub Actions 배포는 계획의 마지막 단계(intent 7)에서 만든다. 그 전까지는 수동으로 배포한다.

## 텍스트 설명 (다이어그램을 읽지 못하는 경우)

### 요청 흐름

1. 사용자 브라우저가 Vercel에서 프론트 화면을 받는다.
2. 브라우저가 같은 도메인의 `/api/...`(campus-polio.vercel.app)로 API를 호출한다. Vercel의 Next.js rewrite가 요청을 API Gateway HTTP API 주소로 넘긴다. 서버 렌더링(SSR) 요청은 Vercel 서버가 그 주소로 직접 보낸다.
   - 인증은 HttpOnly 쿠키(accessToken, refreshToken, SameSite=None, Secure)로 한다. 백엔드가 쿠키 Domain을 지정하지 않으므로 쿠키는 campus-polio.vercel.app의 퍼스트파티 쿠키다.
   - API Gateway 제한: 요청 본문 10MB, 제한 시간 30초(늘릴 수 없음)
3. API Gateway가 VPC Link로 요청을 넘긴다. VPC Link는 Cloud Map에 SRV 레코드로 등록된 Fargate Task의 주소와 포트를 찾는다.
4. Fargate Task(프라이빗 서브넷)가 요청을 처리한다. Task가 0개면 응답하지 못한다.
5. DB가 필요하면 Aurora에 연결한다. Hikari는 `minimum-idle: 0`이라 요청이 없으면 유휴 연결이 닫히고, 연결이 없는 상태가 300초 이어지면 Aurora가 멈춘다. 멈춘 Aurora는 보통 약 15초 뒤 연결을 받는다.
6. S3와 DynamoDB는 게이트웨이 VPC 엔드포인트로 접근한다.
7. Google 공개키, Gmail SMTP, SQS는 퍼블릭 서브넷의 NAT 인스턴스를 거쳐 호출한다. Task가 시작할 때 받는 이미지(ECR API), 비밀값(SSM), 로그 전송(CloudWatch Logs)도 NAT를 거친다. 이미지 레이어는 S3 게이트웨이 엔드포인트로 받는다.
8. 파일 조회는 presigned GET URL(5분)로 브라우저가 S3에서 직접 받는다. 업로드는 presigned PUT URL로 브라우저가 S3에 직접 올리고, 완료를 API로 알린다(intent 6 이후, 10MB 제한 때문에 필수).

### AI 리뷰 비동기 흐름 (intent 5 이후)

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

1. GitHub Actions가 OIDC로 AWS에 인증한다. 장기 액세스 키를 쓰지 않는다.
2. ARM64 이미지를 빌드해 ECR에 push하고, 새 Task Definition으로 ECS 서비스를 배포한다.
3. 워커 Lambda 코드를 갱신한다.
4. 인프라 변경은 GitHub Actions가 `terraform plan`까지만 한다. `terraform apply`는 사람이 plan을 확인한 뒤 직접 실행한다.
5. Terraform은 ECS 서비스의 Task Definition과 desired count 변경을 되돌리지 않는다(`lifecycle { ignore_changes = [...] }`). 배포는 파이프라인이, 0으로 내리기와 다시 올리기는 운영 작업이 맡는다.

### 운영: 데모가 없을 때

1. ECS 서비스의 desired count를 0으로 내린다. Task가 없으므로 DB 연결도 사라지고 Aurora가 300초 뒤 멈춘다.
2. 계속 나가는 비용: NAT 인스턴스와 퍼블릭 IPv4, Cloud Map, Aurora 스토리지, ECR 이미지 저장, CloudWatch 로그 저장
3. 다시 쓸 때 desired count를 1로 올린다. Task 시작과 DB가 깨어나는 시간을 기다린다.
4. 올리고 내리는 방법은 미정이다.

### 구성 요소

| 구성 요소 | 역할 | 값 |
|---|---|---|
| Vercel (프론트) | 화면 제공, `/api` rewrite 프록시 | `NEXT_PUBLIC_API_BASE_URL`을 API Gateway 주소로 설정 |
| AWS Budgets | 비용 알람 | 새 계정에서 가장 먼저 만든다 |
| API Gateway HTTP API | API 진입점 | 요청 100만 건당 1.29달러, 본문 10MB, 제한 시간 30초, 직접 호출 허용(앱 인증으로 보호) |
| VPC Link (V2) | API Gateway에서 프라이빗 서브넷으로 가는 경로 | - |
| AWS Cloud Map | Task 주소 찾기 | ECS 서비스가 SRV 레코드로 등록 |
| ECS Fargate | Spring Boot 메인 API 실행 | ARM64, 0.5 vCPU, 1GB, Fargate Spot, Task 1개(데모가 없으면 0개) |
| Amazon ECR | 컨테이너 이미지 저장소 | ARM64 이미지 |
| VPC 프라이빗 서브넷 | Fargate Task, Aurora, VPC Link 배치 | 퍼블릭 IP 없음 |
| VPC 퍼블릭 서브넷 | NAT 인스턴스 배치 | - |
| NAT 인스턴스 | 외부 API, ECR, CloudWatch Logs, SSM, SQS 경로, SSM 접속 및 Aurora 포트 포워딩 경유지 | t4g.nano, fck-nat (NAT Gateway는 비용 때문에 쓰지 않는다), SSM 인스턴스 프로파일, 키 페어 없음 |
| `aws login` (campuspolio 프로필) | 사람의 AWS 접근 (임시 자격 증명) | AWS 관리형 IAM, IAM 액세스 키는 만들지 않는다 |
| S3 게이트웨이 VPC 엔드포인트 | S3 접근 경로(ECR 이미지 레이어 포함) | 무료 |
| DynamoDB 게이트웨이 VPC 엔드포인트 | DynamoDB 접근 경로 | 무료 |
| S3 버킷 | 파일 저장 | Vercel 도메인 CORS 필요 (presigned PUT용) |
| Aurora MySQL Serverless v2 | 데이터베이스 | 최소 0 ACU(자동 일시 중지), 최대 2 ACU, 대기 300초, Standard 스토리지, writer 하나, 스키마는 Flyway로 관리 |
| SQS 리뷰 큐와 DLQ | AI 리뷰 작업 전달 | intent 5에서 만든다 |
| 워커 Lambda | AI 리뷰 처리(Claude 호출) | Java 21 일반 핸들러, VPC 밖, intent 5에서 만든다 |
| DynamoDB | AI 리뷰 상태와 결과 | 키 reviewId, userId와 projectId 함께 저장, intent 5에서 만든다 |
| SSM Parameter Store | 비밀값 저장 | SecureString: DB 비밀번호, JWT_SECRET, CLAUDE_API_KEY, MAIL_PASSWORD 등. 메인 API는 Task Definition `secrets`로 주입 |
| CloudWatch Logs | Task와 워커 로그 | 보관 기간 짧게(예: 7일) |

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
bootstrap/        상태 저장용 S3 버킷 (따로 먼저 만든다)
modules/
  network/        VPC, 서브넷, NAT 인스턴스, S3·DynamoDB 게이트웨이 엔드포인트
  database/       Aurora 클러스터, Serverless v2 인스턴스, 서브넷 그룹
  storage/        S3 버킷
  app/            ECR, ECS, IAM 역할, 로그 그룹, Cloud Map, API Gateway, VPC Link
```

- 위 모듈 안 리소스는 예상 배치다. 최종 배치와 AI 리뷰 비동기 리소스(SQS, DLQ, DynamoDB, 워커 Lambda)를 둘 모듈은 미정이다.
- IaC 우선: 목표가 IaC 학습이므로 Terraform으로 할 수 있는 것은 Terraform으로 만든다(Budgets 포함). 사람의 AWS 접근은 AWS가 관리하므로 Terraform 대상이 아니다.
- Terraform provider는 `campuspolio` 프로필과 `ap-southeast-2` 리전을 쓴다. 모든 리전 리소스는 이 리전에만 만든다.
- 상태: S3 백엔드, `use_lockfile = true`. 상태 버킷은 bootstrap에서 만들고 버전 관리, 서버 측 암호화, 퍼블릭 접근 차단을 켠다.
- `*.tfstate`, `*.tfvars`는 git에 올리지 않는다.
- 적용 순서: 한 번에 모두 적용하지 않는다. bootstrap, network, database, storage 순서로 하나씩 apply하고 확인한다(network 후 Session Manager로 NAT 인스턴스 접속, database 후 포트 포워딩으로 Aurora 접속). app 모듈은 intent 3(Fargate 배포)에서 만든다.
- database 모듈: `aws_rds_cluster`(engine `aurora-mysql`, Serverless v2 스케일링 설정 최소 0, 최대 2, 대기 300초, Standard 스토리지), `aws_rds_cluster_instance`(인스턴스 클래스 `db.serverless`). 정확한 엔진 버전과 provider 지원은 적용할 때 확인한다.

### 콘솔에서 하는 것 (Terraform으로 할 수 없는 최소한)

- 새로운 AWS 경험 프로젝트 생성 (완료: 계정 930848659732)
- `aws login --profile campuspolio`로 로컬 자격 증명 받기 (완료)
- 지출 한도 설정이 필요하면 AWS Settings에서 한다.

### 비밀값과 상태 파일

Terraform 상태 파일에는 리소스 값이 평문으로 남으므로 비밀값을 상태에 넣지 않는다.

- Aurora 마스터 비밀번호와 SSM 파라미터 값은 상태에 저장되지 않는 write-only 인수를 쓴다. Terraform 1.11 이상과 이를 지원하는 AWS provider 버전이 필요하다(적용할 때 확인).
- write-only 인수를 쓸 수 없으면 SSM 파라미터를 자리표시 값으로 만들고 `lifecycle { ignore_changes = [value] }`를 둔 뒤 실제 값은 콘솔이나 CLI로 넣는다.
- `manage_master_user_password`(Secrets Manager)는 비밀 하나마다 월 요금이 있어 쓰지 않는다.
- 메인 API는 Task Definition의 `secrets`로 SSM 파라미터를 받는다. Task 실행 역할에 `ssm:GetParameters`(기본 키가 아닌 KMS 키면 `kms:Decrypt`도)를 준다.
- 워커 Lambda의 `CLAUDE_API_KEY`는 Terraform 환경 변수로 넣지 않고 워커가 시작할 때 SSM에서 읽는다.

## 단계별로 갖춰지는 시점

한 번에 많이 바꾸지 않도록 Fargate는 인프라와 Flyway 다음 단계에서 올린다.

| 단계 (intent) | 이 구조에서 갖춰지는 것 |
|---|---|
| 1. Terraform 기반 인프라, 컴퓨팅 제외 (infra) | 상태 버킷(bootstrap), Budgets, VPC, 서브넷, NAT 인스턴스(SSM 인스턴스 프로파일 포함), S3·DynamoDB 게이트웨이 엔드포인트, Aurora Serverless v2, S3 버킷, SSM 파라미터. 모듈별로 나눠 apply하고 확인 |
| 2. Flyway 도입 (express) | `V1__init.sql` 작성(기준: `db-schema.md`), 로컬 MySQL 8.0에서 Flyway 적용과 `ddl-auto: validate` 시작 확인. AWS 없이 검증 |
| 3. Fargate 배포 (infra) | Terraform app 모듈(ECR, ECS 클러스터·서비스·Task Definition, IAM 역할, 로그 그룹, Cloud Map, API Gateway HTTP API와 VPC Link), ARM64 이미지로 첫 배포(새 Aurora에 Flyway V1 적용), Vercel `NEXT_PUBLIC_API_BASE_URL` 전환 시점 결정 |
| 4. 코드 정리 (refactor) | STS 호출 제거, Redis 제거, SQL 로그 수준 조정, Hikari를 Aurora 일시 중지 기준으로 변경, DB를 건드리지 않는 헬스 체크 경로, graceful shutdown |
| 5. AI 리뷰 비동기 전환 (compose) | SQS와 DLQ, DynamoDB, 워커 Lambda, 메인 API 202와 조회 API, Claude 타임아웃. 프론트 저장소의 폴링 변경도 필요하다(프론트 저장소에서 작업) |
| 6. presigned 업로드 전환 (compose) | presigned PUT 업로드와 완료 API, S3 버킷 CORS. 프론트 저장소의 `request-project-file-upload.ts` 변경도 필요하다(프론트 저장소에서 작업) |
| 7. CI/CD 전환 (infra) | GitHub Actions OIDC, ARM64 이미지 ECR push, ECS 배포, 워커 Lambda 코드 갱신, terraform plan |

intent 3부터 5, 6까지는 API Gateway 제한 때문에 동기 AI 리뷰가 30초를 넘으면 실패하고, 10MB를 넘는 업로드가 실패한다. intent 5와 6의 순서는 바꿀 수 있다.

## 미정 항목

- 사용자 지정 도메인(가비아에서 산 예전 도메인)을 API Gateway에 붙일지
- desired count를 올리고 내리는 방법과 NAT 인스턴스를 함께 멈출지
- Vercel 주소를 API Gateway로 바꾸는 시점(intent 3)
- 모듈별 리소스 배치, AI 리뷰 비동기 리소스를 둘 모듈
- Hikari 최종 값(intent 4)
- SQS 최대 수신 횟수, 워커 제한 시간, 가시성 제한 시간(intent 5)
- 0 ACU를 지원하는 Aurora MySQL 엔진 버전 (적용할 때 확인)
- Terraform과 AWS provider 버전 (write-only 인수와 Serverless v2 0 ACU 설정 지원 포함, 적용할 때 확인)
- Fargate Spot 가격, Cloud Map 네임스페이스 요금 (적용할 때 확인)
- fck-nat AMI에 SSM 에이전트가 들어 있는지 (적용할 때 확인)
