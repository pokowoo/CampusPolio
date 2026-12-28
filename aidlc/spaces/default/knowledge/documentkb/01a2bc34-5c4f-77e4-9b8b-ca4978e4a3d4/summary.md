CampusPolio의 AWS 네트워크 아키텍처 문서. 두 배포 구조(EC2 + Docker Compose 단일 컨테이너, Amazon EKS)를 네트워크 관점에서 비교한다. 저장소 main-v2, feature/eks-cicd 브랜치 설정과 과거 점검 기록을 바탕으로 작성했으며, AWS 계정을 실시간 조회한 결과는 아니다.

공통 기반: 리전 ap-northeast-2, CampusPolio VPC(vpc-02111b6f512107317, 10.0.0.0/16). Public Subnet subnet-085e7036d9a43f890(2a), Private Subnet subnet-0e672fce8bdbe47ef(2a)와 subnet-029774a8241c28de8(2b). Private Route Table(rtb-01a52706d46eb74de, rtb-0b6404635cb0a0018)의 기본 경로는 NAT Gateway(nat-046d84cb7481de02b, Public IP 43.203.93.108)로 향한 기록이 있다. RDS MySQL(campuspolio-db)은 Public Access Disabled로 두고 애플리케이션 측 보안 그룹에서 3306을 허용하는 방향이다. 객체 저장은 S3.

아키텍처 A (EC2): 경로는 api.campuspolio.cloud, Elastic IP 43.202.192.177, EC2(i-0215d8d08a6ca59ff, 10.0.7.204) 호스트의 Nginx(80/443), 127.0.0.1:8080에 바인딩된 Spring Boot Backend 컨테이너 순이다. Redis 컨테이너는 Compose 내부 네트워크(redis:6379)로만 통신하고 호스트에 공개하지 않는다. 8080은 Loopback 바인딩이라 외부에서 직접 접근할 수 없다. 배포는 GitHub Actions, Docker Hub(woojinlee2/campuspolio:latest), SSH, docker compose pull/up 순.

아키텍처 B (EKS): 클러스터 CampusPolio-eks, Node Group CampusPolio-nodegroup(t3.medium, Private Subnet 2개). 경로는 Internet-facing ALB(80/443, ACM 인증서, 443 리다이렉트), Ingress(ingressClassName alb, AWS Load Balancer Controller), ClusterIP Service campuspolio-backend:8080, Backend Pod(replicas 2) 순이다. target-type ip라서 ALB Target Group이 Pod IP를 직접 대상으로 쓰며 NodePort를 거치지 않는다. Pod는 ServiceAccount campuspolio-backend-sa와 EKS Pod Identity(IAM Role CampusPolio-Backend-PodRole)로 S3 등 AWS 권한을 얻는다. 이미지는 ECR에 저장하고, 배포는 GitHub Actions(OIDC로 STS 인증), ECR Push, 매니페스트 Tag 변경 커밋, Argo CD Sync 순의 GitOps 방식이다.

보안 경계 요점: 외부 진입은 A에서는 EC2 자체, B에서는 ALB뿐이며 Worker Node와 Pod는 직접 노출하지 않는다. RDS는 애플리케이션 측 보안 그룹을 소스로 3306만 허용하는 방식을 권장한다. 네트워크 도달성(Security Group, Route)과 IAM 권한은 별개 계층이다.

미확정 항목(단정 금지): EC2 서브넷의 현재 Route Table과 IGW 경로, EC2/RDS/ALB/Node 보안 그룹의 실제 규칙, ALB가 생성된 실제 Public Subnet, VPC Endpoint(S3, ECR, STS) 존재 여부와 NAT 경유 여부, Node Group 현재 크기(기록상 desired 0일 수 있음), ACM 인증서 상태, hello.campuspolio.cloud 실습 리소스 삭제 여부, EKS에서의 Redis 배치 방식. 문서 7장에 이를 확인하는 읽기 전용 AWS CLI 명령이 있다.
