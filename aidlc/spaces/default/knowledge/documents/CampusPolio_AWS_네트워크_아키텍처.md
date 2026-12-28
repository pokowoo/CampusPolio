# CampusPolio AWS 네트워크 아키텍처

> 목적: CampusPolio의 두 배포 구조인 **EC2 단일 애플리케이션 컨테이너 구조**와
> **Amazon EKS 구조**를 네트워크 관점에서 비교·정리한다.
>
> 기준: 이전 대화 기록과 `pokowoo/CampusPolio` 저장소의 `main-v2`,
> `feature/eks-cicd` 브랜치에서 확인한 설정을 바탕으로 작성했다.
>
> 주의: 아래 문서는 확인된 리소스와 설정을 중심으로 재구성한 아키텍처 문서다.
> AWS 계정의 현재 상태를 실시간으로 조회한 결과는 아니므로, 현재 리소스 상태나
> 변경된 라우팅·보안 그룹 규칙은 콘솔 또는 CLI로 최종 확인해야 한다.

---

## 1. 두 아키텍처 한눈에 보기

| 구분 | EC2 단일 애플리케이션 컨테이너 | Amazon EKS |
|---|---|---|
| 애플리케이션 실행 | EC2 내부 Docker Compose | EKS Worker Node의 Kubernetes Pod |
| 애플리케이션 컨테이너 | Spring Boot Backend 컨테이너 1개 | Backend Pod 복수 실행 가능 |
| 보조 컨테이너 | Redis 컨테이너 | Redis 사용 여부/배치 별도 확인 |
| 외부 진입점 | EC2 Elastic IP → Nginx | Internet-facing ALB → Ingress |
| 리버스 프록시/라우팅 | EC2 호스트의 Nginx | AWS Load Balancer Controller가 관리하는 ALB 및 Kubernetes Service |
| 이미지 저장소 | Docker Hub | Amazon ECR |
| 배포 | GitHub Actions → SSH → Docker Compose | GitHub Actions → ECR → Git 변경 → Argo CD Sync |
| DB | 기존 Amazon RDS MySQL | 기존 Amazon RDS MySQL 재사용 |
| 객체 저장 | Amazon S3 | Amazon S3 |
| 확장 | EC2 인스턴스/컨테이너 운영자가 직접 확장 | Deployment replicas 및 Node Group 확장 |
| 네트워크 핵심 | EC2에 대한 인바운드 통제와 Nginx 프록시 | ALB, 서브넷, Node/Pod, Service, Ingress 경로 |

## 2. 공통 AWS 네트워크 기반

### 2.1 확인된 VPC 및 리소스

| 항목 | 확인된 값 |
|---|---|
| VPC 이름/식별 | CampusPolio VPC |
| VPC ID | `vpc-02111b6f512107317` |
| VPC CIDR | `10.0.0.0/16` |
| AWS 리전 | `ap-northeast-2` (서울) |
| 기존 EC2 | `i-0215d8d08a6ca59ff` |
| EC2 서브넷 | `subnet-085e7036d9a43f890` |
| EC2 사설 IP | `10.0.7.204` |
| EC2 Elastic IP | `43.202.192.177` |
| RDS 식별자 | `campuspolio-db` |
| RDS 상태(기록 당시) | `available` |
| RDS 연결 VPC | CampusPolio VPC |

### 2.2 확인된 RDS 서브넷

RDS DB Subnet Group에 포함된 것으로 대화에서 확인한 서브넷:

- `subnet-0e672fce8bdbe47ef`
- `subnet-085e7036d9a43f890`
- `subnet-029774a8241c28de8`
- `subnet-0bd04bfc3cba408a1`

RDS가 Publicly Accessible인지 여부와 실제 DB 서브넷별 라우팅은 배포 버전과 무관하게
RDS 콘솔 및 VPC 라우팅 테이블에서 확인해야 한다. 기존 대화에서는 RDS Public
Access를 Disabled로 유지하고 애플리케이션 측 보안 그룹에서 DB 포트 접근을
허용하는 방향으로 구성했다고 기록되어 있다.

### 2.3 라우팅 관련 기록

이전 네트워크 점검에서 다음 Private Route Table 연결을 확인했다.

| Route Table | 연결 서브넷 | 기록된 라우트 |
|---|---|---|
| `rtb-01a52706d46eb74de` | `subnet-0e672fce8bdbe47ef` | `10.0.0.0/16 → local`, 기본 경로 → NAT Gateway |
| `rtb-0b6404635cb0a0018` | `subnet-029774a8241c28de8` | `10.0.0.0/16 → local`, 기본 경로 → NAT Gateway |

위 NAT 경로는 당시 점검 기록이다. 현재 NAT Gateway와 라우트의 상태가 그대로인지
확인해야 한다. EC2가 배치된 `subnet-085e7036d9a43f890`의 현재 Route Table은
이 자료만으로 확정하지 않는다.

---

# 3. 아키텍처 A — EC2 + Docker Compose 단일 애플리케이션 컨테이너

## 3.1 구성 개요

이 구조에서는 Spring Boot 애플리케이션을 하나의 Backend 컨테이너로 실행한다.
Redis는 별도 컨테이너로 실행하고, Nginx는 Docker 컨테이너가 아니라 EC2 호스트에
설치하여 외부 요청을 Backend 컨테이너로 전달한다.

```mermaid
flowchart TB
    U[사용자 브라우저]
    DNS[api.campuspolio.cloud]
    EIP[EC2 Elastic IP<br/>43.202.192.177]
    subgraph VPC["CampusPolio VPC · 10.0.0.0/16"]
      subgraph EC2["EC2 · 10.0.7.204"]
        NGINX["Nginx<br/>Host OS · TCP 80/443"]
        subgraph COMPOSE["Docker Compose"]
          APP["Backend 컨테이너<br/>Spring Boot · 8080"]
          REDIS["Redis 컨테이너<br/>6379"]
        end
      end
      RDS[(Amazon RDS MySQL)]
    end
    S3[(Amazon S3)]
    U --> DNS --> EIP --> NGINX
    NGINX -->|"127.0.0.1:8080"| APP
    APP -->|"Docker 내부 네트워크<br/>redis:6379"| REDIS
    APP -->|"TCP 3306<br/>VPC 내부 통신"| RDS
    APP -->|"AWS API / HTTPS"| S3
```

> DNS 레코드가 위 Elastic IP를 가리키는 구성으로 운영한 기록을 바탕으로 그렸다.
> DNS의 현재 레코드 값과 HTTPS 인증서/리다이렉트 설정은 별도 확인 대상이다.

## 3.2 요청 흐름

1. 사용자가 `api.campuspolio.cloud`로 HTTPS 요청을 보낸다.
2. DNS가 EC2의 Elastic IP(`43.202.192.177`)를 반환한다.
3. EC2 보안 그룹이 허용한 포트로 트래픽이 EC2에 도달한다.
4. EC2 호스트의 Nginx가 요청을 수신한다.
5. Nginx가 `http://localhost:8080`으로 요청을 프록시한다.
6. Docker 포트 바인딩 `127.0.0.1:8080:8080`을 통해 Backend 컨테이너에 전달된다.
7. Backend는 Docker Compose 내부 DNS 이름 `redis`로 Redis에 접근한다.
8. Backend는 VPC 내부 연결로 RDS MySQL에 접근하고, AWS API를 통해 S3를 사용한다.

## 3.3 실제 Docker Compose 네트워크 설정

저장소 `docker-compose.yml`에서 확인한 핵심 설정:

```yaml
services:
  backend:
    image: woojinlee2/campuspolio:latest
    container_name: campus-backend
    depends_on:
      - redis
    ports:
      - "127.0.0.1:8080:8080"
    environment:
      REDIS_HOST: redis
      REDIS_PORT: 6379
      SPRING_PROFILES_ACTIVE: prod
    restart: unless-stopped

  redis:
    image: redis:7-alpine
    container_name: campus-redis
    command: redis-server --appendonly yes
    volumes:
      - redis-data:/data
    restart: unless-stopped

volumes:
  redis-data:
```

환경 변수 중 DB 접속 정보, JWT Secret, Google OAuth, SMTP 및 외부 API 키는
실제 값을 문서에 넣지 않았다.

### 중요한 포트 바인딩 의미

`127.0.0.1:8080:8080`은 EC2의 모든 네트워크 인터페이스가 아니라 Loopback
인터페이스에만 호스트 포트를 공개한다.

따라서 일반적인 외부 클라이언트는 EC2 공인 IP의 `8080` 포트로 직접 접속할 수
없고, EC2 내부 Nginx가 `localhost:8080`으로 접근하는 구조다.

- 외부 사용자 → Nginx: 80/443
- Nginx → Backend: EC2 Loopback의 8080
- Backend → Redis: Compose 내부 네트워크의 6379
- Redis 6379 포트는 Compose 설정에서 호스트에 공개하지 않음

## 3.4 Nginx 설정

저장소의 `etc/nginx/sites-available/api`에서 확인한 설정:

```nginx
server {
    listen 80;
    server_name api.campuspolio.cloud;

    location / {
        proxy_pass http://localhost:8080;

        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

이 파일에 보이는 설정은 HTTP 80 리스너다. HTTPS는 과거 Certbot을 이용해
구성·운영한 이력이 있으나, 현재 인증서와 Nginx의 443 설정 전문은 이 파일만으로
확정하지 않는다.

## 3.5 보안 그룹 관점

| 통신 방향 | 포트 | 허용 대상/조건 |
|---|---:|---|
| Internet → EC2 | 80 | 웹 요청 수신 |
| Internet → EC2 | 443 | HTTPS 요청 수신 |
| Internet → EC2 | 8080 | 외부 공개하지 않음. Loopback 바인딩 |
| Backend → Redis | 6379 | 같은 Docker Compose 내부 네트워크 |
| EC2 → RDS | 3306 | RDS 보안 그룹에서 EC2 보안 그룹을 소스로 허용하는 방식 권장 |
| Backend → S3 | 443 | AWS API 통신. IAM 권한도 별도 필요 |

> 위 표는 통신 설계 관점이다. 실제 EC2/RDS Security Group의 현재 인바운드·
> 아웃바운드 규칙 전체를 조회한 결과는 아니다.

## 3.6 배포 흐름

```mermaid
flowchart LR
    DEV[개발자 Push]
    GH[GitHub Actions]
    BUILD[Gradle Build]
    IMAGE[Docker Image Build]
    HUB[Docker Hub Push]
    SSH[SSH 접속]
    EC2[EC2]
    COMPOSE[Docker Compose Pull / Up]
    DEV --> GH --> BUILD --> IMAGE --> HUB
    HUB --> SSH --> EC2 --> COMPOSE
```

- GitHub Actions가 Java 21 환경에서 Gradle 빌드를 수행한다.
- Docker Hub에 `woojinlee2/campuspolio:latest` 이미지를 Push한다.
- SSH로 EC2에 접속한다.
- `docker compose down`, `pull`, `up -d` 순서로 컨테이너를 갱신한다.
- 기존 Workflow에는 사용하지 않는 Docker 이미지를 정리하는 단계도 있다.

---

# 4. 아키텍처 B — Amazon EKS 기반 컨테이너 오케스트레이션

## 4.1 구성 개요

EKS 구조에서는 사용자가 EC2에 직접 접속하는 대신 AWS Application Load Balancer가
외부 트래픽을 수신한다. ALB는 Kubernetes Ingress 설정을 바탕으로 Backend
Service에 트래픽을 전달하고, Service가 실제 Backend Pod로 연결한다.

EKS Worker Node는 Private Subnet에 배치하는 방향으로 구성했다. 외부에서 직접
Worker Node에 접근하기보다 ALB를 통해 애플리케이션에 접근하는 구조다.

```mermaid
flowchart TB
    USER[사용자 브라우저]
    DNS[api.campuspolio.cloud]
    subgraph AWS["AWS ap-northeast-2"]
      subgraph VPC["CampusPolio VPC · 10.0.0.0/16"]
        subgraph PUBLIC["Public Subnet"]
          ALB["Internet-facing ALB<br/>HTTP 80 / HTTPS 443"]
          NAT["NAT Gateway<br/>Private 리소스의 외부 통신"]
        end
        subgraph PRIVATE["Private Subnets"]
          subgraph EKS["CampusPolio-eks"]
            ING["Kubernetes Ingress"]
            SVC["Backend Service<br/>ClusterIP :8080"]
            POD1["Backend Pod"]
            POD2["Backend Pod"]
            NODE["EKS Worker Nodes"]
            POD1 --- NODE
            POD2 --- NODE
          end
        end
        RDS[(Amazon RDS MySQL)]
      end
      ECR[(Amazon ECR)]
      S3[(Amazon S3)]
    end
    USER --> DNS --> ALB
    ALB --> ING --> SVC
    SVC --> POD1
    SVC --> POD2
    POD1 --> RDS
    POD2 --> RDS
    POD1 --> S3
    POD2 --> S3
    NAT -. "Private Subnet의 외부 통신 경로" .-> ECR
```

> EKS의 ALB는 Ingress와 AWS Load Balancer Controller를 통해 생성·연결하는
> 구성이며, `target-type: ip` 설정이므로 ALB Target Group이 Pod IP를 대상으로
> 삼는 형태다. 위 그림은 논리도이며 NAT와 ECR의 실제 통신 경로는 VPC Endpoint
> 존재 여부에 따라 달라질 수 있다.

## 4.2 확인된 EKS 네트워크 정보

| 항목 | 확인된 값 |
|---|---|
| EKS Cluster | `CampusPolio-eks` |
| 리전 | `ap-northeast-2` |
| VPC | `vpc-02111b6f512107317` (CampusPolio VPC 사용 기록) |
| VPC CIDR | `10.0.0.0/16` |
| Public Subnet | `subnet-085e7036d9a43f890` (`ap-northeast-2a`) |
| Private Subnet A | `subnet-0e672fce8bdbe47ef` (`ap-northeast-2a`) |
| Private Subnet B | `subnet-029774a8241c28de8` (`ap-northeast-2b`) |
| Node Group | `CampusPolio-nodegroup` |
| Node 배치 | Private Subnet 2개 |
| 기록된 인스턴스 유형 | `t3.medium` |
| NAT Gateway | `nat-046d84cb7481de02b` |
| NAT Public IP | `43.203.93.108` |
| NAT Private IP | `10.0.3.192` |

EKS 구축 초기에 다른 인스턴스 유형 및 노드 수로 실습한 이력이 있으므로,
위 값은 이후 구축 기록에서 확인된 설정을 기준으로 한다.

## 4.3 Ingress → Service → Pod 흐름

실제 저장소의 `eks-lab/backend/backend-ingress.yaml`에서 확인한 주요 설정:

```yaml
metadata:
  annotations:
    alb.ingress.kubernetes.io/scheme: internet-facing
    alb.ingress.kubernetes.io/target-type: ip
    alb.ingress.kubernetes.io/listen-ports: '[{"HTTP": 80}, {"HTTPS": 443}]'
    alb.ingress.kubernetes.io/certificate-arn: <ACM_CERTIFICATE_ARN>
    alb.ingress.kubernetes.io/ssl-redirect: '443'
spec:
  ingressClassName: alb
  rules:
    - host: api.campuspolio.cloud
      http:
        paths:
          - path: /
            pathType: Prefix
            backend:
              service:
                name: campuspolio-backend
                port:
                  number: 8080
```

주요 의미:

- `scheme: internet-facing`: 외부 인터넷에서 접근 가능한 ALB를 생성한다.
- `target-type: ip`: Target Group에 EC2 Node가 아닌 Pod IP를 등록한다.
- `listen-ports`: ALB에서 HTTP 80과 HTTPS 443을 수신한다.
- `certificate-arn`: HTTPS Listener에 ACM 인증서를 연결한다.
- `ssl-redirect`: HTTP 요청을 HTTPS로 리다이렉트한다.
- `ingressClassName: alb`: AWS Load Balancer Controller가 이 Ingress를 처리한다.

저장소의 `backend-service.yaml`:

```yaml
apiVersion: v1
kind: Service
metadata:
  name: campuspolio-backend
  namespace: default
spec:
  type: ClusterIP
  selector:
    app: campuspolio-backend
  ports:
    - name: http
      port: 8080
      targetPort: 8080
      protocol: TCP
```

저장소의 `backend-deployment.yaml`에는 `replicas: 2`, `containerPort: 8080`,
`serviceAccountName: campuspolio-backend-sa`가 설정되어 있다.

### 실제 요청 경로 요약

1. 브라우저가 `api.campuspolio.cloud`에 HTTPS 요청을 보낸다.
2. DNS가 ALB 주소를 반환한다.
3. Internet-facing ALB가 443 포트에서 TLS 연결을 처리한다.
4. ALB Target Group이 Ingress에서 정의한 Backend Pod IP로 요청을 전달한다.
5. Kubernetes Service가 선택한 Backend Pod가 요청을 처리한다.
6. Backend Pod가 RDS, S3 등 외부 의존 서비스에 접근한다.

`target-type: ip`에서는 ALB가 Pod IP를 직접 Target으로 사용한다. 따라서
일반적인 NodePort 경유 흐름과 구분해야 한다.

## 4.4 서브넷과 라우팅 역할

| 구성 요소 | 배치/역할 |
|---|---|
| Internet-facing ALB | Public Subnet에 배치되는 외부 진입점 |
| EKS Worker Node | Private Subnet에 배치 |
| Backend Pod | Worker Node에서 실행 |
| NAT Gateway | Private Subnet 리소스의 인터넷 방향 아웃바운드 통신에 사용 |
| RDS | VPC 내 DB Subnet Group에 배치 |
| S3 | AWS 관리형 객체 스토리지. 인터넷 경유 또는 S3 Gateway Endpoint 등으로 연결 가능 |

Private Subnet의 기본 경로가 NAT Gateway로 향하면 Node 또는 Pod에서 외부
인터넷으로 나가는 통신이 가능하다. 다만 ECR, S3, STS 등에 대한 통신이 NAT를
통하는지 VPC Endpoint를 통하는지는 실제 Endpoint 및 라우팅 구성을 확인해야 한다.

## 4.5 보안 경계

| 통신 구간 | 포트 | 설계상 허용 범위 |
|---|---:|---|
| Internet → ALB | 443 | 외부 HTTPS |
| Internet → ALB | 80 | HTTPS 리다이렉트용 HTTP |
| ALB → Backend Pod | 8080 | ALB 보안 그룹에서 Pod/Node 측 대상 포트로 전달 |
| Backend Pod → RDS | 3306 | RDS 보안 그룹에서 EKS 측 보안 그룹을 소스로 허용 |
| Backend Pod → S3 | 443 | IAM Role 권한과 네트워크 경로 필요 |
| Worker Node → AWS APIs | 443 | ECR 이미지 Pull, STS 등 필요한 AWS API 통신 |
| Argo CD → GitHub | 443 | Git Repository 조회 |
| GitHub Actions → AWS STS/ECR | 443 | OIDC 인증 및 이미지 Push |

위 표는 필요한 통신 관계를 정리한 것이며 실제 Security Group, Network ACL,
Pod Security Group 적용 여부를 전부 조회한 결과는 아니다.

## 4.6 EKS Pod의 AWS 서비스 접근

Backend Deployment는 다음 ServiceAccount를 사용한다.

```yaml
spec:
  template:
    spec:
      serviceAccountName: campuspolio-backend-sa
```

대화에서 확인된 Pod Identity 구성:

| 항목 | 값 |
|---|---|
| ServiceAccount | `campuspolio-backend-sa` |
| Namespace | `default` |
| IAM Role | `CampusPolio-Backend-PodRole` |
| 방식 | EKS Pod Identity |

Pod Identity는 애플리케이션 Pod가 AWS Access Key를 직접 보유하지 않고,
연결된 IAM Role의 임시 자격 증명을 사용하도록 하는 인증 구성이다.

네트워크 연결만 가능하다고 S3 접근이 허용되는 것은 아니다. S3 접근에는 IAM
정책이 별도로 필요하다.

## 4.7 EKS CI/CD 및 GitOps 흐름

```mermaid
flowchart TD
    DEV[개발자 코드 Push]
    GHA[GitHub Actions]
    BUILD[Gradle Build]
    IMG[Docker Image Build]
    OIDC[GitHub OIDC → AWS STS]
    ECR[Amazon ECR Push]
    YAML[Deployment Image Tag 변경]
    GIT[Git Commit / Push]
    ARGO[Argo CD]
    K8S[Kubernetes Deployment Sync]
    POD[Backend Pod 교체/실행]
    DEV --> GHA --> BUILD --> IMG --> OIDC --> ECR
    ECR --> YAML --> GIT --> ARGO --> K8S --> POD
```

역할 분리:

- GitHub Actions: 애플리케이션 빌드, 이미지 생성, ECR Push, 매니페스트 Tag 갱신
- Amazon ECR: 컨테이너 이미지 저장
- Argo CD: Git에 선언된 Kubernetes 리소스 상태를 클러스터에 동기화
- EKS: Pod와 Service 등 Kubernetes 워크로드 실행

---

# 5. 두 구조의 네트워크 차이

## 5.1 외부 요청 진입점

**EC2 구조**

```text
Internet
  → EC2 Elastic IP
  → EC2 Security Group
  → Nginx (80/443)
  → 127.0.0.1:8080
  → Backend Container
```

**EKS 구조**

```text
Internet
  → DNS
  → Internet-facing ALB (80/443)
  → Ingress Rule
  → ALB Target Group (Pod IP)
  → Backend Pod
```

EC2 구조에서는 EC2 인스턴스 자체가 외부 진입점이다. EKS 구조에서는 ALB가
외부 진입점이며 Worker Node와 Pod는 외부에 직접 노출하지 않는 방향으로 설계한다.

## 5.2 애플리케이션 내부 통신

| 항목 | EC2 Docker Compose | EKS |
|---|---|---|
| Backend 주소 | `localhost:8080`으로 호스트에 바인딩 | Kubernetes Service DNS/ClusterIP |
| Redis 주소 | Compose 서비스명 `redis:6379` | 실제 Redis 배치 방식 별도 확인 |
| 인스턴스 내부 분산 | 단일 Backend 컨테이너 | Service가 여러 Pod로 트래픽 분산 |
| 헬스 체크/복구 | Docker restart policy | Kubernetes Probe 및 Controller 설정에 따름 |
| 수평 확장 | 컨테이너/EC2 운영자가 직접 구성 | Deployment replicas 및 Node 확장 |

## 5.3 운영 관점 차이

| 항목 | EC2 단일 컨테이너 | EKS |
|---|---|---|
| 네트워크 구성 난이도 | 상대적으로 단순 | ALB, Ingress, CNI, Service, Subnet 등 고려 |
| 외부 노출 관리 | EC2 Security Group + Nginx | ALB Security Group + Target Group + Pod/Node 네트워크 |
| 고가용성 | EC2 단일 장애 지점 존재 가능 | 다중 Pod/노드/가용 영역으로 확장 가능하나 실제 구성 필요 |
| 배포 방식 | SSH 및 Compose 재기동 | GitOps 기반 선언형 배포 |
| 비용 요소 | EC2, EBS, EIP, RDS, NAT 등 | EKS Cluster, Worker Node, ALB, NAT, ECR, RDS 등 |
| 운영 복잡도 | 낮음~중간 | 중간~높음 |

---

# 6. 최종 확인이 필요한 항목

다음 값은 현재 자료만으로 단정하지 않는다.

1. EC2 서브넷 `subnet-085e7036d9a43f890`의 현재 Route Table 및 Internet Gateway 경로
2. EC2 Security Group의 실제 인바운드/아웃바운드 규칙
3. RDS Security Group에서 허용하는 실제 소스 Security Group과 포트
4. EKS ALB가 실제 어느 Public Subnet에 생성되어 있는지
5. EKS Worker Node Security Group과 ALB Security Group의 현재 규칙
6. VPC Endpoint(S3 Gateway, ECR API/DKR, STS 등) 구성 여부
7. EKS Node Group의 현재 Desired/Min/Max Size와 노드 실행 상태
8. EKS ALB 및 ACM 인증서의 현재 상태
9. `hello.campuspolio.cloud` 실습용 ALB 및 관련 리소스의 삭제 여부
10. Redis가 EKS 버전에서 별도 Pod/관리형 서비스 중 어떤 형태로 운영되는지

## 7. AWS CLI로 현재 구성 확인하기

아래 명령은 조회용이다. 리소스를 변경하지 않는다.

### VPC 및 서브넷

```bash
aws ec2 describe-vpcs \
  --vpc-ids vpc-02111b6f512107317 \
  --region ap-northeast-2

aws ec2 describe-subnets \
  --filters Name=vpc-id,Values=vpc-02111b6f512107317 \
  --region ap-northeast-2
```

### 라우팅 테이블

```bash
aws ec2 describe-route-tables \
  --filters Name=vpc-id,Values=vpc-02111b6f512107317 \
  --region ap-northeast-2
```

### Internet Gateway 및 NAT Gateway

```bash
aws ec2 describe-internet-gateways \
  --filters Name=attachment.vpc-id,Values=vpc-02111b6f512107317 \
  --region ap-northeast-2

aws ec2 describe-nat-gateways \
  --filter Name=vpc-id,Values=vpc-02111b6f512107317 \
  --region ap-northeast-2
```

### EC2 및 보안 그룹

```bash
aws ec2 describe-instances \
  --instance-ids i-0215d8d08a6ca59ff \
  --region ap-northeast-2

aws ec2 describe-security-groups \
  --filters Name=vpc-id,Values=vpc-02111b6f512107317 \
  --region ap-northeast-2
```

### RDS

```bash
aws rds describe-db-instances \
  --db-instance-identifier campuspolio-db \
  --region ap-northeast-2
```

### EKS

```bash
aws eks describe-cluster \
  --name CampusPolio-eks \
  --region ap-northeast-2

aws eks list-nodegroups \
  --cluster-name CampusPolio-eks \
  --region ap-northeast-2

aws eks describe-nodegroup \
  --cluster-name CampusPolio-eks \
  --nodegroup-name CampusPolio-nodegroup \
  --region ap-northeast-2
```

### ALB 및 Target Group

```bash
aws elbv2 describe-load-balancers \
  --region ap-northeast-2

aws elbv2 describe-target-groups \
  --region ap-northeast-2
```

---

## 8. 핵심 요약

- **EC2 단일 컨테이너 구조**는 `Elastic IP → Nginx → Backend Container`가
  핵심 경로다. Redis는 Docker Compose 내부 네트워크에서 Backend와 통신한다.
- **EKS 구조**는 `ALB → Ingress → ClusterIP Service → Backend Pod`가 핵심
  경로다. Ingress의 `target-type: ip` 설정으로 ALB가 Pod IP를 대상으로 사용한다.
- 두 구조 모두 CampusPolio VPC 안의 기존 RDS MySQL과 S3를 애플리케이션의
  데이터/객체 저장소로 활용하는 방향이다.
- Private Subnet의 리소스가 외부 AWS API에 접근할 때 NAT Gateway 또는 VPC
  Endpoint 중 어떤 경로를 사용하는지 확인해야 한다.
- 네트워크 연결(Security Group/Route)과 AWS 서비스 권한(IAM)은 별개의 계층이다.
  예를 들어 S3에 네트워크로 도달할 수 있어도 IAM 권한이 없으면 객체 작업은 거부된다.
