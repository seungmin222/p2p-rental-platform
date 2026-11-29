# fix/notification-batch-insert 결정 기록

## 요약
- API 변경 없음, Flyway·엔티티 변경 없음. 새 파일: `notification/service/NotificationBatchWriter`(큐·워커·종료), `NotificationBatchTxService`(조회 → 다건 INSERT, JdbcTemplate), `NotificationCommand`. `global/config/NotificationListenerExecutor`는 삭제(대체). `RentalNotificationPort`에 `enqueue` 추가.
- 바뀐 곳: `RentalNotificationEventListener`·`ReviewNotificationListener`가 큐에 넣기만 한다. 설정은 `app.notification.executor.*` → `app.notification.batch.*`(size 100·max-wait-ms 20·pool-size 4·queue-capacity 5000).
- 결과(`docs/experiments/load-test.md` "배치 저장 후"): 예약 100명 쉼 0에서 알림 저장률 한 건씩 29~34% → 워커 4 배치 81~91%(워커 2는 57~60%, 6은 97%). 200명 쉼 1초는 버림 0 유지. 실패 0·중복 예약 0쌍·Hikari 대기 초과 0.
- 남은 일: 쉼 0에서는 아직 약 10~20%를 버린다(받아들인 한계). 더 올리려면 Hikari 풀 크기(범위 밖, 운영 RDS `max_connections` 확인 뒤). 운영 `Notification listener task dropped`·`Notification push dropped` 경고 로그 경보.

## 결정
- **D-notification-batch-insert-01** [사용자] 알림 저장 AFTER_COMMIT 리스너(대여·후기)만 큐 + 배치 워커로 보낸다. 포트를 직접 부르는 서비스·배치(연체·리마인더·보증금·AI)는 그대로 동기 `send`다. 까닭: 이들은 트랜잭션·락 밖에서 호출되고 빈도가 낮으며 저장 결과·오류 처리를 호출한 쪽이 기대한다. 부하 병목도 예약 직후 폭주 경로뿐이다.
  - 위치: RentalNotificationEventListener#onNotification, ReviewNotificationListener#onReviewWritten, RentalNotificationAdapter#enqueue
- **D-notification-batch-insert-02** [사용자] 묶는 방식은 별도 스케줄러 없이 워커가 큐에서 "최대 N건 또는 최대 T ms 중 먼저"로 꺼내 한 번에 저장한다. 제안값 N=100, T=20ms, 워커 4, 큐 5000(`app.notification.batch.*`, policies.md에 두지 않음). 워커 4개는 Hikari 10개 중 6개를 요청용으로 남기는 값이다(직전 브랜치 스레드 수와 같다). (번복 2026-11-29 [사용자] 처음엔 워커 2(요청용 8개)였으나 측정에서 워커 2는 저장률 약 60%, 4는 81~91%, 6은 97%여서 4로 올림, 승인: 스레드 메시지 "4로 진행"(cmsg_013tHRb8Zb6ZX1iH1qjENka8KfAmSm8fT7DAqxVXrDx2Lp)) 스케줄러·버퍼 이중 구조는 flush 시점이 둘로 갈려 종료 처리만 복잡해진다.
  - 위치: NotificationBatchWriter#workerLoop, application.yml `app.notification.batch`
- **D-notification-batch-insert-03** [사용자] 저장은 JdbcTemplate 다건 VALUES 한 문장이고 id는 getGeneratedKeys로 받는다. rewriteBatchedStatements는 JDBC URL을 환경마다 바꿔야 해서 쓰지 않는다. 엔티티·Flyway 변경 없음(erd.md 그대로).
  - 위치: NotificationBatchTxService#insert
- **D-notification-batch-insert-04** [사용자] 중복 방지는 ① 묶음 안 중복을 메모리에서 제거 ② (member_id, event_id) 조회로 이미 있는 키 제거 ③ 남은 것만 INSERT. INSERT IGNORE·ON DUPLICATE KEY는 쓰지 않는다(IGNORE는 FK·길이 오류까지 삼키고, ON DUPLICATE는 새로 저장됐는지 알 수 없다). 다른 서버와 겹쳐 유니크 위반이 나거나 어떤 이유로든 묶음이 실패하면 그 묶음만 한 건씩 기존 `NotificationService.send`로 다시 저장한다. 유니크 제약이 최종 방어선이다.
  - 위치: NotificationBatchTxService#insertBatch, NotificationBatchWriter#process, NotificationBatchWriter#saveOneByOne
- **D-notification-batch-insert-05** [사용자] 실시간 전달(STOMP)은 묶음이 커밋된 뒤 새로 저장된 알림마다 보낸다(저장된 id 필요). 최대 T(20ms)+저장 시간만큼 늦어지는 것을 받아들인다. 묶음 안 순서는 큐 도착 순서다.
  - 위치: NotificationBatchWriter#process
- **D-notification-batch-insert-06** [에이전트] 버림·종료 규칙은 직전 브랜치와 같다. 큐가 가득 차거나 종료 중이면 버리고 경고 로그(`Notification listener task dropped`, 운영 경보용 문구 유지). 종료는 SmartLifecycle(웹 서버보다 늦은 PHASE)에서 새 입력을 막고 워커가 큐를 비울 때까지(마지막 묶음 포함) 최대 10초 기다리며, 넘기면 남은 건수를 경고 로그로 남기고 버린다. 직전 결정(D-… 없음, 예전 notes)의 규칙을 구조만 바꿔 유지한 것이다.
  - 위치: NotificationBatchWriter#offer, NotificationBatchWriter#stop
- **D-notification-batch-insert-07** [에이전트] 리스너는 `RentalNotificationPort.enqueue`를 부른다(`send`와 계약은 같고 저장만 큐에 맡김). 리스너가 `send`를 그대로 부르면 어댑터가 큐 여부를 알 수 없고, 테스트 가짜 포트(`FakeRentalNotificationPort`)의 기록·실패 주입을 유지하려고 포트에 메서드를 더했다.
  - 위치: RentalNotificationPort#enqueue, RentalNotificationAdapter#enqueue
- **D-notification-batch-insert-08** [에이전트] 테스트 프로필은 `app.notification.batch.async=false`: 큐 없이 호출 스레드에서 크기 1짜리 묶음으로 같은 저장 코드를 바로 실행해 기존 알림 테스트가 그대로 통과한다. 비동기·작은 풀 회귀는 `NotificationAsyncPoolIntegrationTest`(async=true)가 맡는다.
  - 위치: NotificationBatchWriter#offer, NotificationBatchWriterTest, NotificationBatchTxServiceIntegrationTest
- **D-notification-batch-insert-09** [에이전트] 실시간 전달(STOMP)은 저장 워커가 아니라 전달 전용 스레드 1개(`notify-push`)와 전달 큐(용량은 저장 큐와 같음)에서 한다. 전달 큐가 차면 전달만 버리고 경고 로그(1000건마다 한 번). D-05(커밋 뒤 전달·T ms 지연 허용)를 바꾸지 않고 전달 스레드만 나눈 것이다. 까닭: 첫 측정에서 `StompNotificationPushPort.push` 100건이 가끔 수 초(최대 3.6s) 걸려 저장 워커가 밀려 큐가 찼다(DB 저장은 묶음당 15~80ms). DB 저장이 기준이고 전달은 부가 경로라는 설계 결정과 맞다.
  - 위치: NotificationBatchWriter#process, NotificationBatchWriter#pushLoop
