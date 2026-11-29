# 상태 머신과 Enum 코드

**규칙**: 상태 변경은 반드시 도메인 엔티티의 전이 메서드(예: `rental.handover(...)`)를 통해서만 한다. 서비스·컨트롤러에서 `setStatus()` 직접 호출 금지. 허용되지 않은 전이는 `BusinessException(ErrorCode.RENTAL_INVALID_TRANSITION)`(409). 도메인별 예외 클래스를 따로 만들지 않는다(`docs/conventions.md` §2). 모든 대여 상태 변경은 `rental_status_histories`에 (from, to, changedBy, reason, changedAt)을 기록한다. 시스템(배치)이 바꾼 경우 `changedBy = null`, reason에 배치명.

## 1. 대여 상태 `RentalStatus`

| 코드 | 한글(UI) | 의미 |
| --- | --- | --- |
| `PENDING_PAYMENT` | 결제 대기 | 예약 성공, 15분간 기간 선점 |
| `RESERVED` | 대여 예정 | 결제 완료, 인계 전 |
| `RENTING` | 대여 중 | 제공자가 인계 확인함 |
| `OVERDUE` | 연체 | 반납 예정일 경과 |
| `RETURNED` | 반납 완료(상태 확인 대기) | 대여자 반납 요청함. 보증금 보류 협의 중에도 이 상태 유지 |
| `COMPLETED` | 거래 완료 | 보증금 처리 끝 |
| `CANCELED` | 취소 | |

화면 배지에는 RETURNED를 '상태 확인 대기'로 표시한다(`frontend/CLAUDE.md` RENTAL_STATUS).

```mermaid
stateDiagram-v2
    direction LR
    [*] --> PENDING_PAYMENT : 예약 요청(중복 검사 통과)
    [*] --> RESERVED : 예약 요청(결제 금액 0원)
    PENDING_PAYMENT --> RESERVED : 결제 승인·보증금 동결
    PENDING_PAYMENT --> CANCELED : 15분 미결제 / 금액 불일치 / 사용자 취소
    RESERVED --> RENTING : 제공자 인계 확인(사진 등록)
    RESERVED --> CANCELED : 시작일 전 취소(수수료 규칙) / 시작일 후 양측 동의 / 시작일+3일 인계 없음 자동 취소
    RENTING --> RENTING : 대여 연장(최대 2회·회당 7일)
    RENTING --> OVERDUE : 반납 예정일 경과(배치)
    RENTING --> RETURNED : 반납 요청(사진·체크리스트)
    OVERDUE --> RETURNED : 반납 요청 / 미반납 신고(예정일+7일 이후)
    RETURNED --> RETURNED : 상태 확인 '이상' → 보증금 HELD
    RETURNED --> COMPLETED : '정상' / 3일 자동 / 차감 합의·자동 수락·관리자 확정 후 보증금 처리 완료
    COMPLETED --> [*]
    CANCELED --> [*]
```

### 전이 표

| From | To | 트리거 | 주체 | 가드 조건 | REQ |
| --- | --- | --- | --- | --- | --- |
| — | PENDING_PAYMENT | 예약 요청 | 대여자 | 본인 물품 아님, 기간 유효, 겹침 없음, 대표 동네 인증, 결제 금액 > 0 | 013 |
| — | RESERVED | 예약 요청 | 대여자 | 위와 같고 결제 금액 = 0 (무료 대여) | 013 |
| PENDING_PAYMENT | RESERVED | 결제 승인 | 시스템 | 금액 일치 | 024 |
| PENDING_PAYMENT | CANCELED | 결제 만료 | 시스템 | 생성 후 15분 경과 | 013, 024 |
| PENDING_PAYMENT | CANCELED | 금액 불일치 | 시스템 | confirm 요청 금액 ≠ 서버 계산 금액 | 024 |
| PENDING_PAYMENT | CANCELED | 사용자 취소 | 당사자 | 수수료 없음 | 015 |
| RESERVED | RENTING | 인계 확인 | 제공자 | 오늘 ≥ startDate, 사진 1~5장 | 017 |
| RESERVED | CANCELED | 단독 취소 | 대여자 또는 제공자 | 오늘 < startDate, 또는 대여자이고 startDate ≤ 오늘이며 같은 물품의 앞 대여가 연체 중(종료일이 지난 RENTING·OVERDUE, open-issues #7). 환불액은 `policies.md` §2 취소 수수료 표 | 015 |
| RESERVED | CANCELED | 양측 동의 취소 | 당사자 | 오늘 ≥ startDate, 한쪽 요청 + 상대 동의(48시간 내), 전액 환불 | 015 |
| RESERVED | CANCELED | 인계 없음 자동 취소 | 시스템 | 오늘 > startDate + 3일, 전액 환불 | 017 |
| RENTING | RENTING | 연장 | 대여자 | 연장 횟수 < 2, 일수 ≤ 7, 이후 기간 비어 있음, 추가 결제 완료 | 038 |
| RENTING | OVERDUE | 연체 배치 | 시스템 | endDate < 오늘 | 023 |
| RENTING, OVERDUE | RETURNED | 반납 요청 | 대여자 (또는 제공자 대리 접수) | 사진 1~5장 + 체크리스트 | 018 |
| OVERDUE | RETURNED | 미반납 신고 | 제공자 | 오늘 > endDate + 7일. 사진 없이 전환, D 등급 차감 제안으로 이어짐 | 018, 049 |
| RETURNED | COMPLETED | 상태 확인 '정상' | 제공자 | 보증금 처리 완료(반환액 0이면 PG 생략, 1순위 단계는 생략) | 018, 025 |
| RETURNED | COMPLETED | 자동 정상 처리 | 시스템 | 반납 요청 후 3일, 상태 확인 없음, 보증금 처리 완료 | 018 |
| RETURNED | RETURNED | 상태 확인 '이상' | 제공자 | 이상 내용·사진 필수 → depositStatus=HELD | 018, 049 |
| RETURNED | COMPLETED | 차감 확정 | 대여자 수락 / 72시간 자동 수락 / 관리자 확정 | 남은 금액 반환 완료 | 049 |
| RETURNED | COMPLETED | 환불 재시도 성공 | 시스템 | depositStatus REFUND_FAILED → REFUNDED·FORFEITED | 025 |

보증금 반환이 실패하면(REFUND_FAILED) 대여는 RETURNED에 머물고, 재시도 배치가 성공시키는 시점에 COMPLETED로 바뀐다.

> **결제 없는 대여(payment-enabled=false로 만든 건, 무료 대여)**: 예약 시 바로 `RESERVED` 생성, 취소는 상태만 변경, `RETURNED → COMPLETED`에서 보증금 처리 생략. 상태 확인 '이상'·미반납 신고도 동결된 보증금이 없으면 보류할 금액이 없어 이어서 COMPLETED다(미반납 신고는 OVERDUE → RETURNED → COMPLETED 이력 2건).
>
> **보증금 보류(REQ-049)**: 동결된 보증금이 있으면 상태 확인 '이상'은 RETURNED → RETURNED 이력과 함께 HELD로, 미반납 신고는 OVERDUE → RETURNED와 함께 HELD로 간다. 미반납 신고 건은 판정(정상·이상)하지 않고 차감 확정으로만 끝난다.

### UI 탭 매핑

| 화면 탭 | 포함 상태 |
| --- | --- |
| 빌린 내역 > 대여 예정 | PENDING_PAYMENT, RESERVED |
| 빌린 내역 > 대여 중 | RENTING, OVERDUE, RETURNED |
| 빌린 내역 > 완료 | COMPLETED, CANCELED |
| 캘린더 "예약됨" (=기간 점유) | PENDING_PAYMENT(15분 유효), RESERVED, RENTING, OVERDUE |
| 물품 삭제 불가 조건 | PENDING_PAYMENT, RESERVED, RENTING, OVERDUE, RETURNED |
| 내 물품 > 대여 중 탭 | 해당 물품에 RENTING 또는 OVERDUE 대여가 있음 |

**활성(기간 점유) 상태 집합** `ACTIVE_FOR_PERIOD = {PENDING_PAYMENT(만료 전), RESERVED, RENTING, OVERDUE}` — 중복 검사·캘린더·대여 가능 기간 수정 검사에서 공통으로 사용. 상수 하나로 정의할 것.

**점유 구간** 대여의 점유 구간은 `[startDate, 점유 끝]`이다. 점유 끝은 RENTING·OVERDUE(물건이 대여자에게 있음)면 `max(endDate, 오늘)`, 그 외 상태는 `endDate`다. 종료일이 지난 미반납 대여는 반납될 때까지 오늘을 점유해, 오늘을 포함하는 새 예약을 막는다. 반납(RETURNED)으로 벗어나면 점유도 풀린다(open-issues #53). 연체 배치(00:05) 전에 종료일이 지난 RENTING도 같게 본다. 예약 겹침·캘린더·기간 검색·연장 겹침에 적용하고, 대여 가능 기간 수정 검사(REQ-007)만 원래 대여 날짜 `[startDate, endDate]`로 본다.

> 주의: OVERDUE는 endDate가 지나도 물품이 아직 대여자에게 있다. 이미 잡혀 있던 다음 예약은 그대로 두고, 시작일이 오면 다음 예약자에게 `PREVIOUS_RENTAL_OVERDUE`를 보내며 그때부터 앞 대여가 연체 중인 동안 다음 예약자는 수수료 없이 단독 취소할 수 있다(시작일 전은 기존 수수료 표)(`open-issues.md` #7, rental.md REQ-015·023). 새 전이는 없다.

## 2. 보증금 상태 `DepositStatus` (Payment.depositStatus)

| 코드 | 한글 | |
| --- | --- | --- |
| `NONE` | 보증금 없음 | 보증금 0원. 반환·차감 단계를 건너뜀 |
| `FROZEN` | 동결 | 결제 승인 직후 |
| `HELD` | 보류 | 상태 확인 '이상' 또는 미반납 신고 |
| `REFUNDED` | 반환 | 반환액 > 0 을 (부분)취소로 돌려줌. 연체료·차감이 있으면 일부만 반환 |
| `FORFEITED` | 전액 차감 | 연체료·차감으로 반환액이 0원. PG 호출 없음 |
| `REFUND_FAILED` | 반환 실패 | PG 취소 실패 → 배치 재시도, 5회 실패 시 관리자 확인 대상 |

```mermaid
stateDiagram-v2
    direction LR
    [*] --> NONE : 보증금 0원
    [*] --> FROZEN : 결제 승인
    FROZEN --> REFUNDED : 정상 확인 / 3일 자동 / 예약 취소
    FROZEN --> FORFEITED : 연체료가 보증금 전액
    FROZEN --> HELD : 상태 확인 '이상' / 미반납 신고
    HELD --> REFUNDED : 차감 확정 → 남은 금액 부분 취소
    HELD --> FORFEITED : 차감 확정, 남은 금액 0원
    FROZEN --> REFUND_FAILED : PG 취소 실패
    HELD --> REFUND_FAILED : PG 부분 취소 실패
    REFUND_FAILED --> REFUNDED : 배치 재시도(동일 멱등성 키)
```

보증금 0원 결제의 취소 환불이 실패해도 depositStatus는 NONE을 유지한다. 재시도 대상은 `payments.refund_pending_amount`로 찾는다(`erd.md`).

## 3. 정산 상태 `SettlementStatus`

| 코드 | 한글 |
| --- | --- |
| `SCHEDULED` | 지급 예정 |
| `HELD` | 보류 (분쟁 진행 중) |
| `PAID` | 지급 완료 (실제 송금 없음) |

`[거래 완료] → SCHEDULED → (영업일+2 배치) → PAID`, `SCHEDULED ⇄ HELD` (분쟁 접수/종료).

- 분쟁(`InquiryType.DISPUTE`) 접수 시 그 대여의 정산이 SCHEDULED면 HELD. 정산이 아직 없으면 정산을 만들 때 열린(RESOLVED가 아닌) 분쟁이 있으면 처음부터 HELD. PAID는 바꾸지 않는다(open-issues #9).
- HELD → SCHEDULED: 그 대여의 분쟁이 모두 RESOLVED가 될 때(관리자 처리 `PATCH /api/admin/inquiries/{id}`, REQ-057). 대여 행 락 안에서 남은 분쟁을 확인한다. 지급 예정일은 그대로라 지났으면 다음 지급 배치가 지급한다.
- 지급 배치는 SCHEDULED만 고르므로 HELD는 지급되지 않는다. 정산 HELD는 보증금 상태(§2 `HELD`)와 서로 영향을 주지 않는다.

정산 생성 시점: 거래 완료(대여료+연장료+연체료+손상 차감액 기준) 또는 **취소 수수료가 발생한 취소**(수수료 금액 기준). 수수료 없는 취소는 정산을 만들지 않는다.

## 4. 결제 상태 `PaymentStatus` (구현 제안)

명세에는 "결제 상태"만 있고 값이 정의되어 있지 않다. 다음을 제안한다.

| 코드 | 한글 | 의미 |
| --- | --- | --- |
| `READY` | 결제 대기 | 주문 생성(orderId 발급), 승인 전 |
| `APPROVED` | 결제 완료 | PG 승인 완료 |
| `CANCELED` | 환불 완료 | 전액 취소 |
| `PARTIAL_CANCELED` | 부분 환불 | 부분 취소(보증금 반환 등) |
| `FAILED` | 결제 실패 | 승인 실패·금액 불일치 |

한글 표시명은 결제 내역(REQ-033) 화면용이다. READY·FAILED는 결제 내역에 나오지 않는다.

결제 금액이 0원(무료 대여)이면 결제 레코드를 만들지 않는다. 대여료만 있고 보증금이 0원이면 depositStatus=`NONE`.

## 5. 기타 Enum

| Enum | 값 |
| --- | --- |
| `ItemStatus` | `AVAILABLE`(대여 가능), `HIDDEN`(숨김), `DELETED`(삭제) — "대여 중"은 상태가 아니라 대여 건으로 파생 |
| `ItemCondition` | `LIKE_NEW`(새 상품급), `LIGHTLY_USED`(사용감 적음), `USED`(사용감 있음) |
| `RegionRange` | `NEAR`(1.5km), `NORMAL`(3km), `FAR`(6km) |
| `InspectionPhase` | `HANDOVER`(인계), `RETURN`(반납) |
| `InspectionResult` | `NORMAL`(정상), `ABNORMAL`(이상) — 제공자 상태 확인 판정 (erd `item_inspections.result`) |
| `DamageGrade` | `A`, `B`, `C`, `D` |
| `DeductionType` | `NONE`, `FIXED`(정액), `ACTUAL`(실비), `FULL`(전액) |
| `CancelReason` | `SCHEDULE_CHANGE`(일정 변경), `ITEM_PROBLEM`(물품 문제), `COUNTERPART_REQUEST`(상대방 요청), `OTHER`(기타, 사유 텍스트 필수) |
| `CancelType` | `RENTER`(대여자 단독), `OWNER`(제공자 단독), `MUTUAL`(양측 동의), `PAYMENT_EXPIRED`, `AMOUNT_MISMATCH`, `NO_HANDOVER`(인계 없음 자동) — 수수료 계산과 페널티 집계(REQ-062)에 사용 |
| `CancelAgreementStatus` | `REQUESTED`, `ACCEPTED`, `REJECTED`, `EXPIRED` |
| `ExtensionStatus` | `PENDING_PAYMENT`(15분 기간 선점), `CONFIRMED`, `CANCELED` |
| `DeductionProposalStatus` | `PROPOSED`, `ACCEPTED`, `REJECTED`, `AUTO_ACCEPTED`(72시간 무응답), `ADMIN_DECIDED` |
| `SettlementSource` | `COMPLETED`(거래 완료), `CANCEL_FEE`(수수료 있는 취소) — 정산 종류(`settlements.source`) |
| `Satisfaction` | `BAD`(별로예요), `GOOD`(좋아요), `BEST`(최고예요) |
| `ComplimentType` | `ON_TIME`(시간 약속), `AS_DESCRIBED`(물품 상태가 설명과 같음), `CLEAN_USE`(깨끗하게 사용) … 확장 가능 |
| `TrustScoreReason` | `REVIEW`(받은 후기), `OVERDUE`(대여자 연체, 반납 요청·미반납 신고 때), `OWNER_CANCEL`(결제 후 시작일 전 제공자 단독 취소) — `trust_score_events.reason` (REQ-054). 노쇼(062)·신고 확정(055)은 그 REQ에서 추가 |
| `MemberStatus` | `ACTIVE`, `SUSPENDED`, `WITHDRAWN` |
| `MemberRole` | `USER`, `ADMIN` |
| `AuthProvider` | `LOCAL`, `KAKAO` |
| `ChatMessageType` | `TEXT`, `IMAGE`, `APPOINTMENT`, `SYSTEM` |
| `ReportStatus` | `PENDING`, `DISMISSED`, `WARNED`, `SUSPENDED` |
| `CategorySuggestionStatus` | `PENDING`, `APPROVED`, `REJECTED` |
| `AiCompareStatus` | `PROCESSING`(비교 중), `DONE`(완료), `FAILED`(실패), `LIMIT_EXCEEDED`(월 한도 초과) — AI 상태 비교 진행(`item_inspections.ai_result.status`, REQ-040). 비교 전은 값 없음(NULL). `PROCESSING`이 `ai.compare.processing-timeout-minutes`를 넘으면 응답에서 `FAILED` |
| `AiChangeType` | `SCRATCH`, `STAIN`, `MISSING_PART`, `BROKEN`, `OTHER` — AI 비교 출력 changeTypes (ai.md REQ-040) |
| `InquiryType` | `GENERAL`(일반 문의), `DISPUTE`(분쟁 — rentalId 필수, 접수 시 정산 보류 §3) — `inquiries.type` (REQ-063) |
| `InquiryStatus` | `RECEIVED`(접수), `IN_PROGRESS`(처리 중), `RESOLVED`(처리 완료) — `inquiries.status`. 접수 시 RECEIVED. 관리자 처리(REQ-057): RECEIVED → IN_PROGRESS, RECEIVED·IN_PROGRESS → RESOLVED(답변 필수, 되돌릴 수 없음). 그 밖의 전이(같은 상태 포함)는 409 `INQUIRY_INVALID_TRANSITION`. 분쟁 RESOLVED는 §3 정산 보류 해제 조건 |
| `ReturnChecklistItem` | `NO_EXTERIOR_DAMAGE`(외관 파손 없음), `ALL_PARTS_INCLUDED`(구성품 전부), `NO_CONTAMINATION`(오염 없음), `WORKS_NORMALLY`(정상 작동), `CONSUMABLES_RESTORED`(충전·소모품 원상 복구) |

### NotificationType

`RESERVATION_CONFIRMED`, `PAYMENT_COMPLETED`, `RESERVATION_CANCELED`, `CANCEL_AGREEMENT_REQUESTED`, `CANCEL_AGREEMENT_RESULT`, `HANDOVER_CONFIRMED`, `HANDOVER_REMINDER`, `RETURN_REMINDER`, `RETURN_REQUESTED`, `LOST_REPORTED`, `INSPECTION_RESULT`, `DEPOSIT_REFUNDED`, `DEPOSIT_HELD`, `DEDUCTION_PROPOSED`, `DEDUCTION_ACCEPTED`, `DEDUCTION_REJECTED`, `OVERDUE`, `PREVIOUS_RENTAL_OVERDUE`, `RENTAL_EXTENDED`, `REVIEW_RECEIVED`, `AI_COMPARE_DONE`, `KEYWORD_MATCHED`(3순위), `APPOINTMENT_REMINDER`(3순위)
