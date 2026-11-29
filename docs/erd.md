# 데이터 모델

## 마이그레이션 번호

Flyway 번호의 단일 기준이다. 마이그레이션을 만드는 브랜치는 **첫 커밋에서 이 표에 행을 넣고 바로 push**해 번호를 선점하고, PR을 만들 때 상태를 "머지"로 바꾼다(develop에 들어간 행은 곧 머지된 것이다). 번호를 고를 때는 develop의 이 표와 원격 작업 브랜치의 이 표를 둘 다 보고 가장 큰 번호 + 1을 쓴다(`docs/git-workflow.md` §4).

| 번호 | 파일 | 브랜치 | 상태 |
| --- | --- | --- | --- |
| V1 | `V1__create_member_tables.sql` | `feat/member-item-entity` (#8) | 머지 |
| V2 | `V2__create_item_tables.sql` | `feat/member-item-entity` (#8) | 머지 |
| V3 | `V3__insert_categories.sql` | `feat/member-item-entity` (#8) | 머지 |
| V4 | `V4__create_rental_tables.sql` | `feat/rental-entity` (#9) | 머지 |
| V5 | `V5__create_rental_cancel_agreements.sql` | `feat/rental-cancel` (#12) | 머지 |
| V6 | `V6__create_item_inspections.sql` | `feat/rental-return` | 머지 |
| V7 | `V7__create_payment_tables.sql` | `feat/payment-core` | 머지 |
| V8 | `V8__create_damage_policies.sql` | `feat/item-crud` | 머지 |
| V9 | `V9__insert_regions.sql` | `feat/item-crud` | 머지 |
| V10 | `V10__create_deduction_proposals.sql` | `feat/payment-deposit` | 머지 |
| V11 | `V11__create_settlements.sql` | `feat/payment-settlement` | 머지 |
| V12 | `V12__create_rental_extensions.sql` | `feat/rental-extension` | 머지 |
| V13 | `V13__add_ai_result_to_item_inspections.sql` | `feat/ai-compare` | 머지 |
| V14 | `V14__create_notifications.sql` | `feat/notification` | 머지 |
| V15 | `V15__create_inquiries.sql` | `feat/admin-inquiry` | 머지 |
| V16 | `V16__create_category_suggestions.sql` | `feat/ai-category` | 머지 |
| V17 | `V17__create_chat_tables.sql` | `feat/chat-core` | 머지 |
| V18 | `V18__create_review_tables.sql` | `feat/review` | 머지 |
| V19 | `V19__create_terms_agreements.sql` | `feat/member-extra` | 머지 |
| V20 | `V20__create_wishes.sql` | `feat/item-wish-recent` | 머지 |
| V21 | `V21__create_item_view_logs.sql` | `feat/item-wish-recent` | 머지 |
| V22 | `V22__add_listing_indexes_to_items.sql` | `chore/query-index-experiment` | 머지 |
| V23 | `V23__add_answer_to_inquiries.sql` | `feat/admin-process` | 머지 |
| V24 | `V24__create_trust_score_events.sql` | `feat/trust-score` | 작업 중 |

## 규칙

- 이름·제약·인덱스 규칙은 `docs/conventions.md` §4. 요약: 테이블 snake_case 복수형, 컬럼 snake_case(JPA 필드 camelCase 자동 변환), MySQL 예약어 금지. 모든 테이블에 `created_at`, `updated_at` (BaseTimeEntity).
- 금액 `INT`(원). 날짜 `DATE`, 시각 `DATETIME(6)`.
- 상태 컬럼은 `VARCHAR` + 영문 Enum 코드 (`state-machines.md`).
- 순위 표기: [1] 1순위 단계에서 필요, [2] 2순위, [3] 3순위. 아직 필요 없는 테이블은 만들지 않는다.

## 핵심 관계

```mermaid
erDiagram
    MEMBER ||--o{ MEMBER_REGION : "인증 동네(최대 2)"
    REGION ||--o{ MEMBER_REGION : ""
    MEMBER ||--o{ ITEM : "제공"
    CATEGORY ||--o{ ITEM : "분류"
    REGION ||--o{ ITEM : "소속 동네"
    ITEM ||--o{ ITEM_IMAGE : ""
    ITEM ||--o{ ITEM_AVAILABLE_PERIOD : ""
    ITEM ||--o{ RENTAL : ""
    MEMBER ||--o{ RENTAL : "대여자"
    RENTAL ||--o{ PAYMENT : "본결제 1 + 연장결제 N"
    RENTAL ||--o{ RENTAL_EXTENSION : ""
    RENTAL ||--o{ ITEM_INSPECTION : "인계·반납"
    RENTAL ||--o| SETTLEMENT : ""
    RENTAL ||--o{ RENTAL_STATUS_HISTORY : ""
    RENTAL ||--o{ RENTAL_CANCEL_AGREEMENT : "양측 동의 취소"
    RENTAL ||--o{ DEDUCTION_PROPOSAL : "차감 협의 이력"
    RENTAL ||--o{ RENTAL_DATE : "날짜별 점유(실험)"
    RENTAL ||--o{ REVIEW : "당사자별 1"
    ITEM ||--o{ CHAT_ROOM : "물품-대여자당 1"
    CHAT_ROOM ||--o{ CHAT_MESSAGE : ""
    CHAT_ROOM ||--|{ CHAT_ROOM_MEMBER : "참여자·읽음 위치"
```

> 원본 ERD는 RENTAL–PAYMENT를 1:1로 그렸지만 대여 연장(REQ-038)이 추가 결제를 만들므로 1:N으로 정리했다. `open-issues.md` #1 참고.

## 회원 [1]

**members**
| 컬럼 | 타입 | 제약 |
| --- | --- | --- |
| id | BIGINT | PK |
| email | VARCHAR(100) | UK |
| password | VARCHAR(100) | BCrypt, 소셜 전용이면 NULL |
| nickname | VARCHAR(10) | UK |
| profile_image_url | VARCHAR(500) | |
| provider | VARCHAR(30) | `LOCAL`/`KAKAO` |
| trust_score | DECIMAL(4,1) | 기본 50.0 (0.5 단위 가산이 있어 정수 불가). clamp(50 + `trust_score_events` delta 합, 0~100) 캐시. 기록과 같은 트랜잭션에서 회원 행 락 안에서 갱신(REQ-054) |
| role | VARCHAR(30) | `USER`/`ADMIN` |
| status | VARCHAR(30) | `ACTIVE`/`SUSPENDED`/`WITHDRAWN` |

**regions** — 행정동 마스터(초기 데이터 적재)
| id PK | code VARCHAR(10) UK(행정동 코드 10자리) | name VARCHAR(30) | sido VARCHAR(20) | sigungu VARCHAR(30) | center_lat DOUBLE | center_lng DOUBLE |

**member_regions**
| id PK | member_id FK | region_id FK | is_primary BOOLEAN | verified_at DATETIME(6) NULL | region_range VARCHAR(30)(`NEAR/NORMAL/FAR`, 기본 NORMAL) |
- UK(member_id, region_id). 회원당 최대 2행, is_primary=true는 1행(애플리케이션 검증).
- 인증 유효 = `verified_at + region.verify-valid-days > now` (`policies.md`).

**terms_agreements** [2] — id, member_id FK→members, terms_type(`TermsAgreementType`: `TERMS_OF_SERVICE`/`PRIVACY_COLLECTION`/`AGE_OVER_14`) VARCHAR(30), terms_version VARCHAR(20)(동의한 버전 스냅샷, `app.terms.*-version`), agreed_at DATETIME(6), created_at, updated_at. UK(member_id, terms_type, terms_version)(재동의 판정 조회도 이 인덱스) — 생성됨(`V19`). 개정 후 재동의하면 새 버전 행을 더하고 옛 행은 남긴다

## 물품 [1]

**categories**
| id PK | code VARCHAR(30) UK | name VARCHAR(30) | parent_id NULL(미사용, FK→categories) | sort_order INT | is_active BOOLEAN(기본 true) |
- 초기 데이터 `V3__insert_categories.sql`(`policies.md` §3).

**items**
| 컬럼 | 비고 |
| --- | --- |
| id PK | |
| owner_id FK→members | |
| region_id FK→regions | 등록 시 대표 동네 |
| category_id FK | |
| name VARCHAR(50), description TEXT(≤2000) | |
| item_condition VARCHAR(30) | `ItemCondition` (`condition`은 MySQL 예약어라 피함) |
| price_per_day INT, deposit INT, item_price INT | item_price는 비공개 |
| address VARCHAR(200), latitude DOUBLE, longitude DOUBLE | 거래 장소 |
| status VARCHAR(30) | `AVAILABLE/HIDDEN/DELETED` |
| view_count, wish_count, chat_count INT | 비정규화 카운터, 기본 0 |
| bumped_at DATETIME(6) | 등록 시 created_at과 동일하게 세팅 → 피드 정렬 키 |

인덱스(도전 과제 ④ 실험 결과 반영, `docs/experiments/query-index.md`):
- `idx_items_status_bumped_at_id_latitude_longitude (status, bumped_at DESC, id DESC, latitude, longitude)` 피드 커서 + 위치 조건 인덱스 안 거르기 — 생성됨(`V22`, V2의 `idx_items_status_bumped_at_id`를 대체)
- `idx_items_owner_id_status (owner_id, status)`, `idx_items_category_id_status (category_id, status)` — 생성됨
- `idx_items_name_description` FULLTEXT `(name, description) WITH PARSER ngram` 키워드 검색(한글·숫자 2~100글자만, 그 밖은 LIKE) — 생성됨(`V22`)
- SPATIAL(POINT SRID 4326)·`(status, latitude, longitude)`는 실험에서 기각(쓰기 비용·옵티마이저 미선택). Geohash는 미실험

**item_images** — id, item_id, url VARCHAR(500), thumbnail_url VARCHAR(500), sort_order INT(0이 대표)
**item_available_periods** — id, item_id, start_date, end_date (같은 물품 내 구간 겹침 금지 — 애플리케이션 검증). 인덱스 `idx_item_available_periods_item_id_start_date (item_id, start_date)`

## 대여 [1]

**rentals**
| 컬럼 | 비고 |
| --- | --- |
| id PK | |
| item_id FK→items, renter_id FK→members | |
| owner_id FK→members | items.owner_id 비정규화(원본 items.owner_id, 생성 시 1회 복사 — 물품 소유자는 바뀌지 않음). 빌려준 내역·제공자 권한 확인을 조인 없이 |
| start_date, end_date DATE | 연장 시 end_date 갱신 |
| rental_fee INT | 최초 대여료 (연장료는 rental_extensions) |
| deposit INT | 예약 시점 스냅샷 (물품 가격 변경과 무관) |
| price_per_day INT | 예약 시점 스냅샷 |
| status VARCHAR(30) | `RentalStatus` |
| payment_expires_at DATETIME(6) NULL | PENDING_PAYMENT 만료 시각 |
| handed_over_at DATETIME(6) NULL | 인계 확인 시각 |
| returned_at DATETIME(6) NULL | 반납 요청(또는 미반납 신고) 시각 — 3일 자동 확인·연체료 기준 |
| completed_at DATETIME(6) NULL | 거래 완료 시각 — 후기 7일 기한·정산 예정일 기준 |
| canceled_at DATETIME(6) NULL | 취소 시각 |
| cancel_type VARCHAR(30), cancel_reason VARCHAR(30), cancel_reason_text VARCHAR(200), canceled_by FK→members NULL | `CancelType`, `CancelReason`. 텍스트 200자는 `cancel.reason-text-max`. 시스템 취소면 canceled_by NULL |
| cancel_fee INT | 기본 0. 취소 수수료 (`policies.md` §2) |
| overdue_fee INT | 기본 0. 반납 시점에 확정 |
| extension_count INT | 기본 0 |
| version BIGINT | 기본 0. `@Version`(낙관적 락) — 기본 경로에서도 켜 둔다 |
- 인덱스 `(item_id, status, start_date, end_date)`(겹침 검사), `(renter_id, status)`(빌린 내역), `(owner_id, status)`(빌려준 내역), `(status, end_date)`(연체·반납 리마인더 배치), `(status, start_date)`(인계 없음 자동 취소), `(status, returned_at)`(자동 확인 배치) — 생성됨(`V4`). 이름은 `idx_rentals_{컬럼들}`.
- FK 이름: members를 세 번 참조하므로 `fk_rentals_members_{owner|renter|canceled_by}`(`conventions.md` §4).
- 기간 겹침은 `rentals`의 시작·종료일 컬럼만으로는 유니크 제약을 걸 수 없다. 대신 아래 `rental_dates`(날짜별 점유)에 유니크 제약을 걸면 DB가 막을 수 있다. 기본 경로는 분산 락 + 검사 쿼리이고, `rental_dates`는 도전 과제 ① 비교 실험의 대상이다.

**rental_dates** [1, 실험용] — item_id, rented_date DATE, rental_id FK, **UK(item_id, rented_date)**. 예약·연장 확정 시 날짜마다 1행 INSERT, 취소·결제 만료·연장 취소 시 삭제. 실험 결과로 채택이 정해지기 전에는 기본 경로에서 쓰지 않는다. 비교 실험(`docs/experiments/concurrency.md`)은 부하 DB에만 만들어 했고(`scripts/load/concurrency/schema.sql`, id PK + `uk_rental_dates_item_id_rented_date`), 채택하지 않아 아직 Flyway 마이그레이션이 없다.

**rental_status_histories** — id, rental_id FK, from_status VARCHAR(30) NULL(생성 이력), to_status VARCHAR(30), changed_by FK→members NULL(시스템), reason VARCHAR(255) NULL(배치명 또는 사유), changed_at DATETIME(6). 인덱스 `idx_rental_status_histories_rental_id_changed_at (rental_id, changed_at)` — 생성됨(`V4`)
**rental_cancel_agreements** [1] — id, rental_id FK, requested_by FK→members, reason VARCHAR(30)(`CancelReason`), reason_text VARCHAR(200) NULL, status VARCHAR(30)(`CancelAgreementStatus`), expires_at DATETIME(6), responded_at DATETIME(6) NULL(만료면 NULL), created_at, updated_at. 인덱스 `(rental_id, status)`, `(status, expires_at)`(만료 배치) — 생성됨(`V5`). 한 대여에 진행 중(REQUESTED이고 expires_at > now)인 요청은 1건만(대여 행 락 안에서 애플리케이션 검증). `@Version` 없음(만료는 벌크 UPDATE).
**rental_extensions** [2] — id, rental_id FK, prev_end_date, new_end_date, additional_fee(스냅샷 price_per_day × 연장 일수), status(`ExtensionStatus`), expires_at(결제 대기 만료 = 요청 + `payment.expire-minutes`, 결제 없이 확정한 행은 요청 시각), payment_id FK NULL(연장의 **현재 주문** — 주문 생성 때 묶고, 승인 실패 뒤 새 주문이면 바꾼다. 승인되면 그 결제. 0원 연장·결제 기능 꺼짐은 NULL), created_at, updated_at. 인덱스 `(status, expires_at)`(만료 배치), `(rental_id, status)`(대여당 결제 대기 1건 검사·연체 배치) — 생성됨(`V12`). PENDING_PAYMENT이고 만료 전인 행의 기간 `(prev_end_date + 1) ~ new_end_date`는 예약 겹침·캘린더 점유 대상. `@Version` 없음(쓰기는 대여 행 락 → 연장 행 락으로 직렬화).

**item_inspections**
| id | rental_id | phase(`HANDOVER/RETURN`) | image_urls JSON | checklist JSON(RETURN만) | note | lost_reported BOOLEAN(미반납 신고, 사진 없음) | result(`NORMAL/ABNORMAL`, 제공자 판정) | result_note | result_image_urls JSON | ai_result JSON [2] (040에서 추가) | written_by | created_at |
- V6에서 생성(ai_result 제외). **ai_result는 V13에서 추가**(RETURN 기록만, NULL = 비교 전·적재 실패·미반납 신고): `{status, result, model, startedAt, finishedAt}`. status는 `AiCompareStatus`(state-machines.md §5), result는 ai.md REQ-040 고정 스키마이고 DONE일 때만 있다. 판정과 따로 쓰이므로 엔티티는 바뀐 컬럼만 UPDATE한다(@DynamicUpdate). UK `uk_item_inspections_rental_id_phase`(rental_id, phase). 제출 후 수정 불가(업데이트 API 없음, 판정 필드만 1회 기록). 사진은 저장소 URL 배열(item_images와 같음). note는 인계 메모·반납 메모 300자, result_note 500자.

## 결제 [2]

**payments**
| 컬럼 | 비고 |
| --- | --- |
| id, rental_id FK | |
| type | `RENTAL`(대여료+보증금) / `EXTENSION`(연장료) |
| order_id UK, payment_key | 토스 |
| amount INT, rental_fee_amount INT, deposit_amount INT | 분리 저장. 결제 금액 0원이면 레코드를 만들지 않음 |
| status | `PaymentStatus` |
| deposit_status | `DepositStatus` (type=RENTAL만) |
| held_at DATETIME(6) NULL | 보증금 보류 시작 — 7일 관리자 확정 기준. 인덱스 `(deposit_status, held_at)`(보류 목록) — `V10` |
| refunded_amount INT | 누적 취소 금액 |
| refund_pending_amount INT NULL | 아직 끝나지 않은 환불액. NULL이 아니면 환불이 남아 있다(재시도 배치 대상). 보증금 0원이라 depositStatus가 NONE인 결제의 취소 환불 실패, TX1 직후 서버 중단도 이 값으로 찾는다 |
| last_refund_attempt_at DATETIME(6) NULL | 마지막 PG 취소 시도 시각(시도마다 기록). 재시도 간격의 기준 |
| refund_retry_count INT, needs_admin_check BOOLEAN | 환불 재시도 횟수, 5회 초과 시 true |
| damage_grade VARCHAR(30) NULL, deduction_amount INT NULL, deduction_reason VARCHAR(500) NULL | **확정된 차감 결과만** (협의 이력은 deduction_proposals). 손상 발생률 집계용. 확정 때 한 번만 쓴다. `held_at`과 함께 `V10`에서 추가 |
| idempotency_key UK | |

**payment_transactions** — 승인·취소 시도 이력: payment_id, action(APPROVE/CANCEL), amount, idempotency_key, result(PENDING/SUCCESS/FAIL), pg_response JSON, created_at, updated_at. 재시도·조정 배치의 근거. PENDING은 PG 호출 전 기록(TX1)이고, 타임아웃으로 결과를 모르면 PENDING으로 남아 조정 배치가 처리한다.

**deduction_proposals** — id, rental_id FK, proposed_by FK→members, grade VARCHAR(30)(`DamageGrade`), amount INT, reason VARCHAR(500), evidence_urls JSON(손상 증빙 사진, 미반납 신고 건·관리자 확정은 빈 배열 가능), receipt_urls JSON NULL(견적서·영수증·구매 내역, 정책 deduction_type `ACTUAL`이면 필수), status VARCHAR(30)(`DeductionProposalStatus`), responded_at DATETIME(6) NULL, created_at, updated_at. 인덱스 `(status, created_at)`(72시간 자동 수락 배치), `(rental_id, id)`(최신 제안) — 생성됨(`V10`). **협의 이력 전용**이며, 확정되면 그 값이 payments에 한 번 복사된다. 관리자 확정도 한 행으로 남긴다(status `ADMIN_DECIDED`, proposed_by = 확정한 관리자, responded_at = 확정 시각). 대여자 응답 기한은 created_at + `deduction.renter-response-hours`로 계산한다(컬럼 없음).

**damage_policies** [1] — (1순위로 당김, 권장 보증금 REQ-006이 쓴다. 테이블·시드는 `feat/item-crud`, open-issues #23) id, category_id, grade, deduction_type, fixed_amount, cap_rate, recommended_deposit_min_rate, recommended_deposit_max_rate (초기값: `policies.md` §4)

**settlements** — id, rental_id UK, owner_id FK→members, source(`SettlementSource`: `COMPLETED`/`CANCEL_FEE`), gross_amount(대여료+연장료+연체료 또는 취소 수수료), fee_amount, deduction_amount, payout_amount, scheduled_date DATE, status(`SettlementStatus`), paid_at DATETIME(6) NULL(지급 배치가 PAID로 바꾼 시각), created_at, updated_at. 인덱스 `(status, scheduled_date)`(지급 배치), `(owner_id, id)`(내 정산 목록) — 생성됨(`V11`). 대여당 하나이며 대여 완료·수수료 취소와 같은 트랜잭션에서 만든다. 받은 돈이 없거나(승인된 RENTAL 결제 없음) 지급액이 0원이면 만들지 않는다

## 관심·조회 [2]

**wishes** — id, member_id FK→members, item_id FK→items, created_at(관심 추가 시각), updated_at, UK(member_id, item_id), 인덱스 `(member_id, id)`(내 관심 목록 최근 추가순)·`(item_id)` — 생성됨(`V20`). 추가·해제는 물품 행을 잠근(SELECT ... FOR UPDATE) 트랜잭션에서 items.wish_count와 함께 갱신한다
**item_view_logs** — id, member_id FK→members, item_id FK→items, viewed_at, created_at, updated_at, UK(member_id, item_id), 인덱스 `(member_id, viewed_at)`(최근 본 순 조회·정리)·`(item_id)` — 생성됨(`V21`) (재조회 시 viewed_at 갱신(`INSERT ... ON DUPLICATE KEY UPDATE`, 앞으로만), 회원당 20건 유지는 기록할 때 넘는 행 삭제)

## 채팅 [2]

**chat_rooms** — id, item_id, renter_id, owner_id, last_message_at, last_message_preview, UK(item_id, renter_id)
**chat_room_members** — room_id, member_id, last_read_message_id, PK(room_id, member_id), INDEX(member_id). **읽음 처리의 유일한 기준**. 방 생성 시 대여자·소유자 두 행
**chat_messages** — id, room_id, sender_id NULL(SYSTEM), type(TEXT·SYSTEM), content VARCHAR(1000), sent_at, INDEX(room_id, id)
- 인덱스 `(room_id, id DESC)` 커서 조회
- 안 읽은 수 = `count(id > last_read_message_id AND (sender_id IS NULL OR sender_id != me))`(SYSTEM 메시지도 센다). 메시지별 "읽음" 표시는 상대의 last_read_message_id와 비교해 계산한다(메시지마다 read_at을 따로 두지 않음).

## 알림 [2]

**notifications** — id, member_id, type, content, target_type, target_id, event_id, is_read, created_at · UK(member_id, event_id) 중복 방지(양측에 같은 event_id를 보내는 알림이 있어 회원별, open-issues #49) · INDEX(member_id, id) 목록, (member_id, is_read) 안 읽은 수
**keywords** [3] — id, member_id, word, region_id
**notification_settings** [3] — member_id, type, enabled

## 신뢰 [2]/[3]

**reviews** — id, rental_id, writer_id, target_id, satisfaction, content(NULL 가능, VARCHAR(300)), created_at, updated_at · UK(rental_id, writer_id) 1회 작성 · INDEX(target_id, id) 받은 후기 목록. 수정·삭제 없음
**review_compliments** — review_id, type · PK(review_id, type). 후기와 함께 한 번만 저장하는 값 컬렉션이라 시각 컬럼이 없다(예외)
**reports** [3] — id, reporter_id, target_type(ITEM/MEMBER/CHAT), target_id, reason, status
**blocks** [3] — blocker_id, blocked_id, UK
**trust_score_events** [3] — id, member_id FK→members, reason VARCHAR(30)(`TrustScoreReason`), delta DECIMAL(4,1), source_id(REVIEW면 reviews.id, 그 밖에는 rentals.id), created_at, updated_at · UK(member_id, reason, source_id) 같은 사건 1회 반영(회원별 합계도 이 인덱스 앞부분을 쓴다) — 점수 재계산·감사용, 쌓기만 하고 고치지 않는다 — 생성됨(`V24`, REQ-054)

## 관리·기타 [3]

**category_suggestions** (REQ-067, 검토는 057) — id, item_id NULL FK→items, member_id FK→members, suggested_name VARCHAR(30), status(`CategorySuggestionStatus`), reviewed_by NULL FK→members, created_at, updated_at. 인덱스 `(status, id)`(검토 목록) — 생성됨(`V16`). AI 등록 보조(카테고리)가 ETC를 고르면 등록 전에 PENDING으로 기록해 item_id가 비어 있다(open-issues #52)
**inquiries** — id, member_id FK→members, rental_id NULL FK→rentals, type(`InquiryType`), content VARCHAR(1000), status(`InquiryStatus`), answer VARCHAR(1000) NULL(관리자 답변, `inquiry.answer-max`), answered_at NULL(답변을 마지막으로 쓴 시각), created_at, updated_at. answer·answered_at은 `V23`(REQ-057). 관리자 목록은 전용 인덱스 없이 PK 순. 인덱스 `(member_id, id)`(내 문의 목록), `(rental_id, status)`(열린 분쟁 검사) — 생성됨(`V15`). 분쟁(DISPUTE)은 rental_id 필수(서비스 검사)
**appointments** (REQ-051) — id, room_id, rental_id NULL, type(HANDOVER/RETURN), scheduled_at, place, latitude, longitude

## Redis 키 규약

| 키 | 용도 | TTL |
| --- | --- | --- |
| `rt:{memberId}:{familyId}` | 기기(로그인)별 현재 유효한 Refresh Token jti | 14일 |
| `rt-families:{memberId}` | 회원의 family 목록 Set (전체 기기 로그아웃용) | 14일 |
| `lock:item:{itemId}` | 예약·연장·기간 수정·물품 삭제 분산 락 | 임대 시간 미지정(watchdog 자동 연장) |
| `view:{itemId}:{memberId or ip}` | 조회수 중복 방지 | 24시간 |
| `viewcount:{itemId}` | DB 기준값으로 초기화한 조회수 누적값(5분마다 DB에 단조 증가 반영, 재시도 멱등) | — |
| `viewcount:dirty` | DB 반영 대기 물품 ID 집합. 반영 중 새 조회가 생기면 다음 회차에 유지 | — |
| `search:popular` | 인기 검색어 Sorted Set | — |
| `search:recent:{memberId}` | 최근 검색어 List | — |
| `recommend:{memberId}` | 추천 결과 | 1시간 |
| `pwreset:token:{token}` | 비밀번호 재설정 토큰(값: memberId). 토큰은 Base64URL 43자만 받는다 | 30분 |
| `pwreset:rate:{email}` | 요청 제한 | 5분 |
| `ai:usage:{yyyyMM}` | AI 호출 월 사용량 카운터 | 해당 월 말 + 1일 |
| `ai:draft:{memberId}:{yyyyMMdd}` | 회원의 하루 AI 등록 보조 횟수 (`ai.draft.per-member-daily`) | 다음 날 끝 |
| `shedlock:*` | ShedLock 배치 락 | lockAtMostFor |
