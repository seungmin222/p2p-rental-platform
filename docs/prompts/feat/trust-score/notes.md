# feat/trust-score 결정 기록 (REQ-054 신뢰 점수)

## 요약
- API: `GET /api/members/{id}` 응답에 `trustScore`·`complimentCounts`, `GET /api/items/{itemId}`의 `owner.trustScore` 추가. Flyway `V24__create_trust_score_events.sql`. 정책 `app.policy.trust.*`.
- 반영 시점: 후기 저장(받은 회원), 반납 요청·미반납 신고(대여자 연체 일수), 결제 후 제공자 단독 취소. 모두 원래 트랜잭션 안에서 `TrustScoreService`가 회원 행 락 → 기록 → 합계로 점수를 다시 계산한다.
- 주요 파일: `review/service/TrustScoreService`·`TrustScoreCalculator`·`RentalTrustScoreAdapter`·`ComplimentCountReader`, `rental/service/RentalTrustScorePort`, `member/service/MemberTrustScoreWriter`, `review/entity/TrustScoreEvent`·`TrustScoreReason`, 테스트 `TrustScoreIntegrationTest`·`TrustScoreCalculatorTest`.
- 남은 일: 노쇼(062)·신고 확정(055)은 그 REQ에서 `TrustScoreReason`·정책 키 추가. 프론트 SCR-13 신뢰 점수·칭찬 횟수 표시, 물품 상세 제공자 점수 표시.

## 점수 계산·기록
- **D-trust-score-01** [에이전트] 점수는 clamp(50 + 전체 delta 합, 0~100)로 합계를 한 번 자르고, 기록마다 잘라 누적하지 않는다. trust.md "초기값 + Σdelta (범위 클램프)"를 글자 그대로 따라야 기록만으로 같은 점수를 다시 계산할 수 있어서다. 그래서 상한에 닿은 뒤의 감점은 넘친 가산부터 상쇄한다.
  - 위치: TrustScoreCalculator#score
- **D-trust-score-02** [에이전트] 후기 하나는 기록 한 행(reason REVIEW, delta = 만족도 + min(칭찬 수 × 0.5, 1.5), source_id = reviews.id)으로 남긴다. 만족도와 칭찬을 나누면 같은 후기에 행이 둘이 되어 유니크 키에 사유가 하나 더 필요하고, 후기를 지우거나 고치지 않아 나눌 일이 없어서다.
  - 위치: TrustScoreService#recordReview, TrustScoreCalculator#reviewDelta
- **D-trust-score-03** [에이전트] 기록 순서는 회원 행 FOR UPDATE → 기록 INSERT → 회원 delta 합을 잠금 읽기(FOR SHARE) → members.trust_score 갱신이다. 같은 회원의 동시 기록이 한 줄로 서고, 합계를 트랜잭션 스냅샷이 아닌 최신 커밋으로 읽어야 먼저 커밋한 기록을 빠뜨리지 않아서다(REPEATABLE READ에서 앞선 일반 조회가 스냅샷을 고정한다). 락 순서는 항상 대여 행 → 회원 행이라 교착이 없다.
  - 위치: MemberTrustScoreWriter#updateLocked, TrustScoreService#record, TrustScoreEventRepository#sumDeltaForShare
- **D-trust-score-04** [에이전트] trust_score_events에 UK(member_id, reason, source_id)를 두고 기록 전 존재 확인은 하지 않는다. 지금 부르는 세 곳(후기 1회, 취소 1회, 반납 요청·미반납 신고 중 하나)은 같은 사건이 두 번 올 수 없어, 두 번 오면 버그로 보고 원래 요청과 함께 롤백되게 했다. 합계 쿼리도 이 인덱스 앞부분(member_id)을 써서 인덱스를 따로 두지 않았다.
  - 위치: TrustScoreEvent, V24__create_trust_score_events.sql
- **D-trust-score-05** [에이전트] 사유(TrustScoreReason)는 REVIEW·OVERDUE·OWNER_CANCEL 세 개만 만들고, 노쇼(062)·신고 확정(055)은 그 REQ를 구현할 때 값과 정책 키(trust.delta 노쇼 −5, 신고 확정 −10)를 더한다. 아직 부르는 곳이 없는 값을 미리 두지 않으려고서다. 기록 메서드가 (회원, 사유, delta, source)만 받아 확장을 막지 않는다.
  - 위치: TrustScoreReason, PolicyProperties.Trust

## 대여·후기 흐름 연결
- **D-trust-score-06** [사용자] 점수 기록은 원래 거래(후기 저장·취소·반납 요청·미반납 신고)와 같은 트랜잭션에서 한다. rental이 정의한 `RentalTrustScorePort`를 review 도메인이 구현하고, 후기는 같은 도메인이라 직접 부른다. 명세가 "변화마다 기록, 재계산·감사 가능"을 요구해 커밋 뒤 리스너가 실패해 기록이 빠지면 안 되어서다(정산 포트와 같은 예외로 backend/CLAUDE.md에 적었다). 결정 카드 cmsg_01QrQWdigmgAWXgPrSoRZ2AE4Qevf6S5gomBh6Nc4HQEH3.
  - 위치: RentalTrustScorePort, RentalTrustScoreAdapter, ReviewTxService#write
- **D-trust-score-07** [사용자] 연체 감점은 반납 요청·미반납 신고 때 한 번, 연체료와 같은 일수(그날 − 반납 예정일)로 −3 × 일수(건당 −10까지)를 기록한다. 연체 배치가 매일 쌓는 방식보다 계산 기준이 하나이고 배치를 건드리지 않는다. 신고 가능 시점(예정일 + 7일)엔 이미 상한이라 반납 전 반영이 늦는 손해가 작다. 결정 카드 cmsg_01QrQWdigmgAWXgPrSoRZ2AENRN27rjvWNHcnVUqeqD4nb.
  - 위치: RentalInspectionTxService#recordOverdueTrustScore, RentalInspectionTxService#requestReturn, RentalInspectionTxService#reportLost, TrustScoreCalculator#overdueDelta, TrustScoreService#recordOverdue
- **D-trust-score-08** [에이전트] 제공자 사유 취소 −5는 결제 후(RESERVED) 제공자 단독 취소에만 준다. 결제 대기 중 취소는 확정된 예약이 아니고(policies.md §2 "결제 대기 중 (누구든)" 행), 062가 대여자 사유 취소에서 결제 대기 취소를 빼는 것과 맞춘다. 양측 동의 취소·인계 없음 자동 취소는 한쪽 탓으로 정할 수 없어 반영하지 않는다(인계 없음의 탓 판정은 062).
  - 위치: RentalCancelTxService#cancel

## 표시
- **D-trust-score-09** [에이전트] 점수는 사용자 프로필(`trustScore`, `complimentCounts`)과 물품 상세 제공자 요약(`owner.trustScore`)에 붙이고, 칭찬 횟수는 받은 적 없는 항목도 0으로 모든 항목을 항목 순서대로 준다. member.md REQ-021·item.md REQ-011이 "054 구현 시"로 남겨 둔 자리가 이 둘이고, 항목이 빠지지 않아야 프론트가 고정된 칩 목록을 그릴 수 있어서다. 프론트 SCR-13 표시는 별도 프론트 브랜치다.
  - 위치: MemberProfileQueryService#getProfile, ComplimentCountReader#countReceived, MemberQueryService#getPublicSummary, ItemQueryService#getDetail
- **D-trust-score-10** [에이전트] 이 브랜치 전에 쓰인 후기·연체·취소는 소급 반영하지 않고 기존 회원 점수는 50.0에서 시작한다. 운영 전이라 쌓인 실데이터가 없고, 소급 마이그레이션은 정책 값(yml)을 SQL에 다시 적어야 해 값이 두 곳에 생겨서다.
