# CloudFront Signed URL

클립 목록 API의 `videoUrl`, `editMetadataUrl`을 CloudFront Signed URL로 발급한다.
사용자별 작업 접근 검사, `urlExpiresAt`, API의 `Cache-Control: no-store`는 유지한다.
DB에는 기존 `s3://bucket/key`를 보관하고, 백엔드와 파이프라인의 S3 읽기·쓰기도 유지한다.

## 활성화

백엔드 프로세스에 다음 환경변수를 전달한다. `.env` 파일을 만드는 것만으로 Spring이
자동으로 읽지는 않으므로, 기존 실행 도구의 환경변수 주입 방식을 사용한다.

```dotenv
CLOUDFRONT_ENABLED=true
CLOUDFRONT_BASE_URL=https://dtuffl2xzzugh.cloudfront.net
CLOUDFRONT_PUBLIC_KEY_ID=K4ITOSOSD23H3
CLOUDFRONT_PRIVATE_KEY_PATH=/run/secrets/cloudfront-private-key.pem
CLOUDFRONT_URL_EXPIRATION=1h
```

도메인과 공개키 ID는 2026-09-11 `captus` AWS 프로필에서 읽기 전용으로 확인한 값이다.
배포 ID는 `E1WWPD7JEWDPVV`, 원본 버킷은
`captus-709045313953-ap-northeast-2-an`이며 Origin Path는 비어 있다.
운영 프로필의 `CHAT_ARCHIVE_BUCKET`이 이 원본 버킷과 일치하는지 확인한다.
다른 버킷의 URI는 기존과 같이 서명을 거절한다.

- `CLOUDFRONT_ENABLED` 기본값은 `false`: 기존 S3/MinIO 서명을 사용한다.
- 활성화 시 도메인, 공개키 ID, 개인키 경로가 필수다. 기본 URL은 경로·쿼리가 없는 HTTPS
  도메인이다. Origin Path가 빈 S3 원본에 객체키를 그대로 대응시킨다.
- `CLOUDFRONT_PUBLIC_KEY_ID`는 **Public Key ID**이지 Key Group ID가 아니다.
- 개인키는 RSA 2048-bit, 암호화되지 않은 PKCS#8 PEM
  (`-----BEGIN PRIVATE KEY-----`) 형식만 지원한다.
  앞서 안내한 `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048`의 출력 형식이다.
- 개인키는 저장소·이미지에 포함하지 않는다. 실행 계정만 읽을 수 있는 파일을 마운트하고
  그 **백엔드 실행 환경 안의 경로**를 지정한다. macOS 개발 시에는
  `/Users/hyunseung/.ssh/captus-cloudfront/private_key.pem`을 사용할 수 있다.
- 개인키는 시작할 때 한 번 읽는다. 키 교체 후에는 백엔드를 재시작한다.
- CloudFront 활성화 상태에서 설정이나 키가 잘못되면 시작에 실패한다.
  서명 실패 시 S3 직접 URL로 우회하지 않는다.
- URL 만료 시각은 CloudFront와 응답 모두 초 단위로 일치시킨다.

## AWS 설정

- 비공개 S3 + OAC의 `SigningBehavior=always`를 사용한다.
- 버킷 정책은 해당 Distribution의 객체 읽기를 허용하고, 기존 백엔드·워커 IAM 권한을
  보존한다. SSE-KMS 객체라면 KMS 키 정책도 확인한다.
- 제공하는 모든 보호 대상 Behavior에 Trusted Key Group을 연결한다. OAC만으로는
  브라우저의 무서명 CloudFront 접근을 차단하지 못한다.
- 변경 가능한 `edit.json`은 캐시 비활성화 또는 버전별 객체키를 사용한다.
  API의 `no-store`는 CloudFront 객체의 캐시 정책을 대신하지 않는다.
- 브라우저의 JSON fetch/영상 편집에 맞는 CORS를 설정한다.
- Signed URL은 만료 전까지 소지자가 사용할 수 있다. 전체 서명 URL을 로그에 남기지 않는다.

## 확인

```bash
./gradlew test --tests '*CloudFrontDownloadUrlSignerTest' \
  --tests '*S3ObjectStorageClientTest' \
  --tests '*CollectionControllerTest'
```

테스트는 임시 RSA 키로 실제 서명을 검증하며, 실제 AWS 키·네트워크는 사용하지 않는다
(S3 테스트는 로컬 Testcontainers MinIO 사용).
AWS 적용 후에는 별도로 정상 URL의 200/영상 Range 요청의 206, 무서명·변조·만료 URL의 403,
S3 익명 직접 접근 차단, 파이프라인 업로드 유지, 편집 문서 갱신을 확인한다.

참고: [CloudFront 서명 URL](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-signed-urls.html),
[S3 OAC](https://docs.aws.amazon.com/AmazonCloudFront/latest/DeveloperGuide/private-content-restricting-access-to-s3.html)
