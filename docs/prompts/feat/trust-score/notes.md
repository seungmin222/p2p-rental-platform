# feat/trust-score 결정 기록 (REQ-054 신뢰 점수)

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
