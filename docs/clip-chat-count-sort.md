# 클립 목록 선택적 채팅 수 정렬

`GET /api/collection-jobs/{jobId}/clips`는 기존처럼 스파이크 시간 오름차순이며,
응답 형식도 유지한다. `sort=spikeSec`로 명시해도 동일하다.

`GET /api/collection-jobs/{jobId}/clips?sort=chatCount`는 기존 채팅 집계를
LEFT JOIN하여 채팅 수 내림차순으로 반환하고, 집계가 있는 항목에 `chatCount`를 추가한다.

- 집계는 해당 수집 작업의 `analysis_job_id`에 연결된 60초 버킷만 사용한다.
- 기준은 `bucket_offset_seconds <= spike_sec < bucket_offset_seconds + 60`이다.
  예를 들어 59.9초는 0초 버킷, 60초는 60초 버킷에 속한다.
- `chatCount`는 클립 전체 구간의 채팅 수가 아니라 스파이크가 속한 버킷의 `message_count`다.
- 동률은 스파이크 시간, 클립 ID 오름차순이다.
- 연결된 분석이나 일치하는 버킷이 없으면 클립은 유지하되 마지막에 배치하고
  `chatCount` 필드는 생략한다. 집계 누락을 채팅 수 0으로 변환하지 않는다.
- 분석 진행 중에는 현재 저장된 집계가 사용되어 값과 순서가 바뀔 수 있다.
- 지원하지 않는 `sort` 값은 400이다. 기존 소유권 검증과 no-store 정책은 유지한다.

파이프라인 이벤트 변경이나 DB 마이그레이션 없이 기존 집계 데이터에 적용된다.
