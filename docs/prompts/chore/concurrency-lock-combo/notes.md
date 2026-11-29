# chore/concurrency-lock-combo 결정 기록

## 요약
- API 변경 없음. 실험 모드 `REDISSON_OPTIMISTIC`(RO)·`REDISSON_PESSIMISTIC_ITEM`(RP1)을 `global/lock/experiment/`에 추가(기본 경로 RC-R 그대로).
- 새 파일: `backend/src/test/java/.../global/lock/experiment/ExperimentRedissonComboIntegrationTest.java`, `scripts/load/concurrency/run-combo.sh`. 결과·해석은 `docs/experiments/concurrency.md` 해석 8.
- 결과: RO·RP1 모두 중복 0·교착 0·version 충돌 0. 경합 p95는 R보다 5~14% 길고, RP1은 경합 없을 때 p95·p99가 늘었다(368/488 vs R 270/347ms).
- 남은 일: 2차 방어 채택 여부는 Redis 장애·락 유실 주입(§8-2)으로 확인해야 한다. RO의 충돌 집계는 충돌 1건 이상으로 검증하지 않았다.

## 결정
- **D-concurrency-lock-combo-01** [사용자] 새 구성은 READ COMMITTED의 RO(Redisson 안에서 낙관적 version)·RP1(Redisson 안에서 물품 행 FOR UPDATE) 2개이고, 시나리오는 기존 C1(3회)·C2·C3·D 그대로 쓴다. 같은 측정 세션의 기준선으로 RC-P1·RC-R도 전체 시나리오를 다시 잰다. 결과 표에는 기존 행을 두고 "재측정" 행을 더한다. 실행 환경 차이를 줄이고, RP1이 P1에 더하는 Redis 비용을 직접 비교하려는 것이다.
  - 위치: scripts/load/concurrency/run-combo.sh
- **D-concurrency-lock-combo-02** [에이전트] 두 모드는 RU처럼 `RedissonRentalLockStrategy.executeWithItemLock` 안에서 기존 O(`withOptimisticRetry`) 메서드와, P1 람다를 뽑아 새로 만든 `lockedItemTransaction`을 부른다. 트랜잭션이 Supplier 안에서 열리고 닫히므로 락 → 트랜잭션 시작 → 커밋 → 락 해제 순서가 된다. RO는 재시도 0으로 잰다(락이 정상이면 충돌이 없어야 하므로 충돌 수 자체가 측정값이다).
  - 위치: ExperimentRentalLockStrategy#executeWithItemLock, ExperimentRentalLockStrategy#lockedItemTransaction, ExperimentLockMode
- **D-concurrency-lock-combo-03** [에이전트] 통합 테스트는 실험 프로퍼티로 컨텍스트를 새로 띄우지 않고, 기본 컨텍스트 빈으로 실험 전략과 RentalService를 직접 만들어 두 모드를 매개변수 테스트로 확인한다. RO가 쓰는 items.version은 운영 스키마에 없으므로(D-concurrency-lock-experiment-04) 테스트 동안만 테스트 DB에 추가했다가 지운다.
  - 위치: ExperimentRedissonComboIntegrationTest#strategy, ExperimentRedissonComboIntegrationTest#addItemVersionColumn, ExperimentRedissonComboIntegrationTest#dropItemVersionColumn
- **D-concurrency-lock-combo-04** [에이전트] RO의 version 불일치는 교착과 같은 409 `COMMON_CONCURRENT_UPDATE`(D-concurrency-lock-experiment-08)라 응답으로는 나눌 수 없어, 충돌 때 INFO 로그 한 줄을 남기고 `run.sh`가 시나리오마다 그 줄 수(`optimistic_conflicts`)를 센다. 교착은 기존대로 `lock_deadlocks` 차이로 센다.
  - 위치: ExperimentRentalLockStrategy#withOptimisticRetry, scripts/load/concurrency/run.sh
- **D-concurrency-lock-combo-05** [에이전트] 실행 스크립트는 `run-combo.sh`를 새로 두고 `run-all.sh`(기존 결과 재현)는 그대로 둔다. 기본 경로(RC-R)를 마지막에 재서 끝나면 앱이 기본 전략으로 돌아가 있게 한다.
  - 위치: scripts/load/concurrency/run-combo.sh
