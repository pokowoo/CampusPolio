# CampusPolio 레거시 아키텍처 (EKS)

> **상태: 레거시, 현재 사용하지 않음.**
> EKS 실험 때의 구조다(관련 브랜치: `feature/eks-cicd`). 이전 AWS 계정은 폐쇄했고 리소스도 모두 지웠다.
> 새 방향(ECS Fargate 전환)은 `fargate-migration-context.md`를 따른다(그 전의 Lambda 방향 `lambda-migration-context.md`는 폐기). 이 문서를 새 인프라 설계의 기준으로 쓰지 않는다.

## 개요

- 이름: AWS EKS 기반 클라우드 네이티브 아키텍처
- 리전: `ap-northeast-2` (서울)
- 사용자 요청은 Route 53 → ALB → EKS Ingress → Service → Backend Pod 순서로 흐른다.
- 배포는 GitHub Actions가 이미지를 ECR에 올리고, Argo CD가 GitHub의 K8s Manifest를 동기화해 클러스터에 반영하는 GitOps 방식이다.

## 다이어그램

```mermaid
flowchart LR
  user["사용자<br/>(웹 브라우저)"] --> r53["Route 53<br/>campuspolio.cloud"]

  subgraph aws["AWS Cloud (ap-northeast-2)"]
    subgraph vpc["VPC (CampusPolio VPC)"]
      subgraph pub["Public Subnet"]
        alb["Application Load Balancer<br/>(ALB)"]
      end
      subgraph eks["Amazon EKS (CampusPolio-eks)"]
        ing["Ingress<br/>(campuspolio-backend)"]
        svc["Service<br/>(ClusterIP)"]
        subgraph ng["Node Group (CampusPolio-nodegroup)"]
          pod["CampusPolio Backend Pod<br/>(Spring Boot)"]
          argo["Argo CD<br/>(GitOps)"]
        end
      end
    end
  end

  r53 --> alb --> ing --> svc --> pod

  dev["개발자"] --> gh["GitHub<br/>(소스 코드 / K8s Manifest)"]
  gh --> gha["GitHub Actions<br/>(빌드 / 테스트 / Docker 이미지 Push)"]
  gha --> oidc["AWS IAM OIDC<br/>(Federation)"]
  oidc --> ecr["Amazon ECR<br/>(Docker Image)"]
  ecr -.->|"이미지 Pull"| pod
  gh -.->|"Manifest 동기화"| argo
  argo -.->|"배포 및 상태 관리"| pod
```

실선은 사용자 요청 흐름, 점선은 배포 흐름(CI/CD와 GitOps)이다.

## 텍스트 설명 (다이어그램을 읽지 못하는 경우)

### 사용자 요청 흐름

1. 사용자(웹 브라우저)가 `campuspolio.cloud`로 접속한다.
2. Route 53이 도메인을 ALB로 연결한다.
3. ALB(Public Subnet)가 요청을 EKS의 Ingress(`campuspolio-backend`)로 보낸다.
4. Ingress가 Service(ClusterIP)로 보낸다.
5. Service가 Node Group(`CampusPolio-nodegroup`)의 CampusPolio Backend Pod(Spring Boot)로 보낸다.

### 배포 흐름 (CI/CD와 GitOps)

1. 개발자가 GitHub에 소스 코드와 K8s Manifest를 push한다.
2. GitHub Actions가 빌드, 테스트를 하고 Docker 이미지를 만든다.
3. GitHub Actions가 AWS IAM OIDC(Federation)로 인증한다. 장기 액세스 키를 쓰지 않는다.
4. 이미지를 Amazon ECR에 push한다.
5. Argo CD가 GitHub의 Manifest를 동기화한다.
6. Argo CD가 클러스터의 배포와 상태를 관리하고, Pod는 ECR에서 이미지를 Pull한다.

### 구성 요소

| 구성 요소 | 역할 | 이름 / 값 |
|---|---|---|
| Route 53 | 도메인 DNS 관리 | `campuspolio.cloud` |
| Application Load Balancer | 외부 요청 수신 (Public Subnet) | - |
| Amazon EKS | 컨테이너 오케스트레이션 | `CampusPolio-eks` |
| Node Group | 워커 노드 | `CampusPolio-nodegroup` |
| Ingress | 클러스터 진입 라우팅 | `campuspolio-backend` |
| Service | 내부 로드밸런싱 | ClusterIP |
| Backend Pod | Spring Boot 애플리케이션 | CampusPolio Backend |
| Argo CD | GitOps 기반 배포 관리 | - |
| GitHub Actions | 빌드, 테스트, 이미지 push | - |
| AWS IAM OIDC | GitHub Actions의 AWS 인증 | Federation |
| Amazon ECR | Docker 이미지 저장소 | - |

## 그림에 없는 것

원본 그림에는 데이터베이스(MySQL), 파일 저장소(S3), Redis, 비밀값 관리 방식이 표시되어 있지 않다. 이 문서도 그 부분은 다루지 않는다.

## 새 방향과 다른 점 (참고)

| 항목 | 이 레거시 구조 | 새 방향 (`lambda-migration-context.md`) |
|---|---|---|
| 실행 환경 | EKS + Argo CD | Lambda (Lambda Web Adapter 컨테이너 이미지) |
| 진입점 | Route 53 → ALB → Ingress | Lambda Function URL (개인 도메인은 나중에) |
| 배포 | GitOps (Argo CD) | GitHub Actions OIDC로 ECR push 후 Lambda 배포 |
| 인프라 관리 | 그림에 표시 없음 | Terraform |
