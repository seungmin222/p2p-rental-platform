package com.team7.rental.global.policy;

import java.math.BigDecimal;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;
import org.springframework.util.unit.DataSize;
import org.springframework.validation.annotation.Validated;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

/**
 * docs/policies.md의 정책 수치. 값은 application.yml app.policy.* 에 두고, 바꾸면 policies.md도 함께 고친다.
 * 도메인 정책은 각 도메인 작업에서 섹션(record)을 추가한다.
 */
@Validated
@ConfigurationProperties("app.policy")
public record PolicyProperties(
	@Valid @NotNull
	Image image,
	@Valid @NotNull
	Region region,
	@Valid @NotNull
	Trust trust,
	@Valid @NotNull
	Rental rental,
	@Valid @NotNull
	Payment payment,
	@Valid @NotNull
	Cancel cancel,
	@Valid @NotNull
	CancelFee cancelFee,
	@Valid @NotNull
	CancelAgreement cancelAgreement,
	@Valid @NotNull
	Handover handover,
	@Valid @NotNull
	Refund refund,
	@Valid @NotNull
	Reconciliation reconciliation,
	@Valid @NotNull
	Inspection inspection,
	/** 키는 return.* 그대로. return이 Java 예약어라 컴포넌트 이름만 다르다 */
	@Valid @NotNull @Name("return")
	Return returnPolicy,
	@Valid @NotNull
	Review review,
	@Valid @NotNull
	RentalHistory rentalHistory,
	@Valid @NotNull
	Member member,
	@Valid @NotNull
	Item item,
	@Valid @NotNull
	PageSize feed,
	@Valid @NotNull
	PageSize myItems,
	@Valid @NotNull
	PageSize itemRentals,
	@Valid @NotNull
	ViewCount viewCount,
	@Valid @NotNull
	OverdueFee overdueFee,
	@Valid @NotNull
	LostReport lostReport,
	@Valid @NotNull
	Deduction deduction,
	@Valid @NotNull
	Deposit deposit,
	@Valid @NotNull
	Settlement settlement,
	@Valid @NotNull
	PaymentHistory paymentHistory,
	@Valid @NotNull
	Extension extension,
	@Valid @NotNull
	Ai ai,
	/** notification.page: 알림 목록 페이지 크기 (REQ-032). size 파라미터를 받지 않는다 */
	@Valid @NotNull
	PageSize notification,
	@Valid @NotNull
	Inquiry inquiry,
	@Valid @NotNull
	Chat chat,
	/** search.page: 검색 페이지 크기 (REQ-010). size 파라미터를 받지 않는다 */
	@Valid @NotNull
	PageSize search,
	@Valid @NotNull
	PageSize profileItems,
	/** wish.page: 내 관심 목록 페이지 크기 (REQ-022). size 파라미터를 받지 않는다 */
	@Valid @NotNull
	PageSize wish,
	@Valid @NotNull
	RecentItems recentItems,
	@Valid @NotNull
	PasswordReset passwordReset) {

	/**
	 * 채팅 (REQ-027·028)
	 *
	 * @param messageMax 메시지 최대 글자 수 (chat.message.max). chat_messages.content VARCHAR(1000)과 같게
	 * @param historyPage 메시지 내역 한 번에 가져오는 건수 (chat.history.page, REQ-028). 요청에서 size를 받지 않는다
	 */
	public record Chat(
		@Positive @Max(1000)
		int messageMax,
		@Positive
		int historyPage) {
	}

	/**
	 * 문의·분쟁 (REQ-063)
	 *
	 * @param contentMax 문의 내용 최대 글자 수 (inquiry.content-max). inquiries.content VARCHAR(1000)과 같게
	 * @param page 내 문의 목록·관리자 문의 목록 페이지 크기 (inquiry.page). 요청에서 size를 받지 않는다
	 * @param answerMax 관리자 답변 최대 글자 수 (inquiry.answer-max, REQ-057). inquiries.answer VARCHAR(1000)과 같게
	 */
	public record Inquiry(
		@Positive
		int contentMax,
		@Positive
		int page,
		@Positive
		int answerMax) {
	}

	public record PageSize(@Positive
	int page) {
	}

	/**
	 * 최근 본 상품 (REQ-035)
	 *
	 * @param max 회원당 남기는 기록 수이자 목록 최대 건수 (recent-items.max)
	 */
	public record RecentItems(@Positive
	int max) {
	}

	public record ViewCount(@Positive
	long dedupeHours) {
	}

	/**
	 * @param originalMaxLongSide 원본 재인코딩 시 긴 변 최대 픽셀 (image.original-max-long-side)
	 * @param thumbnailWidth 썸네일 가로 픽셀 (thumbnail.width)
	 * @param maxPixels 업로드 이미지 최대 픽셀 수(가로 × 세로) (image.max-pixels)
	 */
	public record Image(
		@Positive
		int originalMaxLongSide,
		@Positive
		int thumbnailWidth,
		@Positive
		long maxPixels) {
	}

	/**
	 * @param verifyValidDays 동네 인증 유효 일수 (region.verify-valid-days)
	 */
	public record Region(
		@Positive
		int verifyValidDays,
		@Valid @NotNull
		Range range) {
		public record Range(@Positive
		double normalMeters) {
		}
	}

	/**
	 * 신뢰 점수 (trust.initial·trust.delta, REQ-054). 점수 = clamp(initialScore + Σdelta, minScore, maxScore). 감점 값은 음수로 둔다.
	 *
	 * @param initialScore 가입 시 신뢰 점수 (trust.initial)
	 * @param minScore 범위 하한 (trust.initial 범위 0)
	 * @param maxScore 범위 상한 (trust.initial 범위 100)
	 * @param review 후기 만족도별 가감 (trust.delta 후기)
	 * @param complimentEach 칭찬 1개당 가산 (trust.delta 칭찬)
	 * @param complimentMaxPerReview 후기 하나의 칭찬 가산 상한
	 * @param overduePerDay 연체 1일당 감점 (trust.delta 연체)
	 * @param overdueMaxPerRental 연체 건당 감점 하한(가장 큰 감점)
	 * @param ownerCancel 제공자 사유 취소 감점 (policies.md §2 취소 수수료 표)
	 */
	public record Trust(
		@NotNull
		BigDecimal initialScore,
		@NotNull
		BigDecimal minScore,
		@NotNull
		BigDecimal maxScore,
		@Valid @NotNull
		Review review,
		@NotNull
		BigDecimal complimentEach,
		@NotNull
		BigDecimal complimentMaxPerReview,
		@NotNull
		BigDecimal overduePerDay,
		@NotNull
		BigDecimal overdueMaxPerRental,
		@NotNull
		BigDecimal ownerCancel) {

		public record Review(
			@NotNull
			BigDecimal best,
			@NotNull
			BigDecimal good,
			@NotNull
			BigDecimal bad) {
		}
	}

	/**
	 * @param minDays 최초 예약 최소 일수 (rental.min-days)
	 * @param maxDays 최초 예약 최대 일수 (rental.max-days)
	 * @param lockWait 분산 락 대기 시간 (rental.lock-wait). 임대 시간은 두지 않는다(Redisson watchdog)
	 */
	public record Rental(
		@Positive
		int minDays,
		@Positive
		int maxDays,
		@NotNull
		Duration lockWait) {
	}

	/**
	 * @param expireMinutes 결제 대기 만료 분 (payment.expire-minutes)
	 */
	public record Payment(
		@Positive
		int expireMinutes) {
	}

	/**
	 * 연체료 (REQ-023, policies.md overdue-fee.rate·§4 계산 규칙)
	 *
	 * @param ratePercent 연체 1일당 일 대여료 대비 비율 % (overdue-fee.rate). 1일 연체료 = floor(일 대여료 × ratePercent / 100)
	 */
	public record OverdueFee(
		@Positive
		int ratePercent) {
	}

	/**
	 * @param afterDays 반납 예정일 + 이 일수가 지난(오늘 &gt; endDate + afterDays) 연체 건부터 미반납 신고 가능 (lost-report.after-days)
	 */
	public record LostReport(
		@Positive
		int afterDays) {
	}

	/**
	 * 보증금 차감 (REQ-049)
	 *
	 * @param reasonMax 차감 사유 최대 글자 수 (deduction.reason.max)
	 * @param renterResponseHours 차감 제안에 대여자가 이 시간 동안 응답하지 않으면 자동 수락 (deduction.renter-response-hours)
	 */
	public record Deduction(
		@Positive
		int reasonMax,
		@Positive
		int renterResponseHours) {
	}

	/**
	 * @param holdAgreementDays 보류 시작 후 이 일수가 지나면 관리자 확정 대상 (deposit.hold-agreement-days)
	 */
	public record Deposit(
		@Positive
		int holdAgreementDays) {
	}

	/**
	 * 제공자 정산 (REQ-039)
	 *
	 * @param feeRatePercent 수수료율 % (settlement.fee-rate). 원 미만 절사
	 * @param payoutDelayBusinessDays 완료(취소)일 기준 지급까지 영업일 수 (settlement.payout-delay). 주말만 제외
	 * @param page 정산 내역 페이지 크기 (settlement.page). 요청에서 size를 받지 않는다
	 */
	public record Settlement(
		@PositiveOrZero @Max(100)
		int feeRatePercent,
		@PositiveOrZero
		int payoutDelayBusinessDays,
		@Positive
		int page) {
	}

	/**
	 * AI 공통·상태 비교(REQ-040)·등록 보조(REQ-067). ai.compare.per-rental(대여 건당 1회)은 수치가 아니라 반납 기록의 ai_result가 비어 있을 때만
	 * 맡는 규칙이다
	 *
	 * @param monthlyLimit 월 호출 한도 (ai.monthly-limit). 기능 공통, 재시도도 1건으로 센다. 넘으면 호출하지 않고 LIMIT_EXCEEDED
	 * @param maxRetry 응답 형식 오류 재시도 (ai.max-retry). 첫 호출 + 이 횟수
	 * @param imageMaxLongSide 보내기 전 긴 변 축소 기준 px (ai.image-max-long-side, 토큰 절약)
	 */
	public record Ai(
		@Positive
		int monthlyLimit,
		@PositiveOrZero
		int maxRetry,
		@Positive
		int imageMaxLongSide,
		@Valid @NotNull
		Compare compare,
		@Valid @NotNull
		Draft draft) {

		/**
		 * @param processingTimeoutMinutes 이 시간이 지나도 PROCESSING이면 응답에서 FAILED로 보인다 (ai.compare.processing-timeout-minutes)
		 */
		public record Compare(
			@Positive
			int processingTimeoutMinutes) {
		}

		/**
		 * 등록 보조 (REQ-067)
		 *
		 * @param timeoutSeconds 요청 하나에서 AI를 기다리는 총 시간, 형식 오류 재시도 포함 (ai.draft.timeout-seconds)
		 * @param perMemberDaily 회원당 하루 요청 횟수 (ai.draft.per-member-daily). 넘으면 호출하지 않고 LIMIT_EXCEEDED
		 */
		public record Draft(
			@Positive
			int timeoutSeconds,
			@Positive
			int perMemberDaily) {
		}
	}

	/**
	 * 대여 연장 (REQ-038). 결제 대기 시간은 따로 두지 않고 payment.expire-minutes를 쓴다(policies.md)
	 *
	 * @param maxCount 대여 한 건당 확정 연장 최대 횟수 (extension.max-count)
	 * @param maxDaysPer 한 번에 늘릴 수 있는 최대 일수 (extension.max-days-per)
	 */
	public record Extension(
		@Positive
		int maxCount,
		@Positive
		int maxDaysPer) {
	}

	/**
	 * 결제·보증금 내역 (REQ-033)
	 *
	 * @param defaultRangeMonths from·to를 생략했을 때 조회 기간 (payment-history.default-range)
	 * @param page 페이지 크기 (payment-history.page). 요청에서 size를 받지 않는다
	 */
	public record PaymentHistory(
		@Positive
		int defaultRangeMonths,
		@Positive
		int page) {
	}

	/**
	 * @param reasonTextMax 취소 사유 텍스트 최대 글자 수 (cancel.reason-text-max). 사유 OTHER면 필수
	 */
	public record Cancel(
		@Positive
		int reasonTextMax) {
	}

	/**
	 * 대여자 단독 취소 수수료 (policies.md §2 취소 수수료 표)
	 *
	 * @param ratePercent 대여료 대비 수수료율 % (cancel-fee.rate-percent)
	 * @param freeUntilDaysBefore 시작일 이 일수 전까지는 수수료 없음 (cancel-fee.free-until-days-before)
	 */
	public record CancelFee(
		@PositiveOrZero @Max(100)
		int ratePercent,
		@Positive
		int freeUntilDaysBefore) {
	}

	/**
	 * @param expireHours 양측 동의 취소 요청이 상대 무응답으로 만료되는 시간 (cancel-agreement.expire-hours)
	 */
	public record CancelAgreement(
		@Positive
		int expireHours) {
	}

	/**
	 * @param autoCancelDays 시작일 + 이 일수까지 인계 확인이 없으면 자동 취소, 전액 환불 (handover.auto-cancel-days)
	 */
	public record Handover(
		@Positive
		int autoCancelDays) {
	}

	/**
	 * 환불 재시도 (refund.retry)
	 *
	 * @param maxRetry 최대 재시도 횟수. 다 실패하면 관리자 확인 대상
	 * @param interval 재시도 간격
	 */
	public record Refund(
		@Positive
		int maxRetry,
		@NotNull
		Duration interval) {
	}

	/**
	 * @param lookbackHours 조정 배치가 대조하는 최근 결제 범위 (reconciliation.lookback-hours)
	 */
	public record Reconciliation(
		@Positive
		int lookbackHours) {
	}

	/**
	 * 인계·반납 기록 (REQ-017·018)
	 *
	 * @param handoverMemoMax 인계 메모 최대 글자 수 (inspection.handover-memo-max)
	 * @param abnormalNoteMax 상태 확인 '이상' 내용 최대 글자 수 (inspection.abnormal-note-max)
	 */
	public record Inspection(
		@Valid @NotNull
		Images images,
		@Positive
		int handoverMemoMax,
		@Positive
		int abnormalNoteMax) {

		/**
		 * 인계·반납·판정 사진 (inspection.images.*)
		 *
		 * @param min 최소 장수 (inspection.images.min). 판정 '이상' 사진도 이 범위
		 * @param max 최대 장수 (inspection.images.max)
		 * @param maxFileSize 장당 최대 용량 (inspection.images.max-file-size)
		 */
		public record Images(
			@Positive
			int min,
			@Positive
			int max,
			@NotNull
			DataSize maxFileSize) {
		}
	}

	/**
	 * 반납 (REQ-018). yml·policies.md 키는 return.* 이다({@link Name}으로 바인딩).
	 *
	 * @param noteMax 반납 메모 최대 글자 수 (return.note-max). 체크리스트에 false 항목이 있으면 필수
	 * @param autoConfirmDays 반납 요청 후 이 일수가 지나면 자동 '정상' 처리 (return.auto-confirm-days)
	 */
	public record Return(
		@Positive
		int noteMax,
		@Positive
		int autoConfirmDays) {
	}

	/**
	 * @param writeDeadlineDays 거래 완료(completed_at) 후 후기 작성 기한 일수 (review.write-deadline-days)
	 * @param contentMax 후기 내용 최대 글자 수 (review.content.max). reviews.content VARCHAR(300)과 같게
	 * @param page 받은 후기 목록(REQ-034) 페이지 크기 (review.page). 요청에서 size를 받지 않는다
	 */
	public record Review(
		@Positive
		int writeDeadlineDays,
		@Positive
		int contentMax,
		@Positive
		int page) {
	}

	/**
	 * @param page 빌린 내역(REQ-019) 페이지 크기 (rental-history.page). 요청에서 size를 받지 않는다
	 */
	public record RentalHistory(
		@Positive
		int page) {
	}

	/**
	 * 회원 입력 규칙 (REQ-001·005). 비밀번호 구성(영문·숫자·특수문자 모두 포함)은 수치가 아니라 DTO의 @Pattern에 둔다.
	 *
	 * @param emailMax 이메일 최대 글자 수 (member.email.max)
	 * @param password 비밀번호 글자 수 (member.password)
	 * @param nickname 닉네임 글자 수 (member.nickname)
	 */
	/**
	 * 비밀번호 재설정 (REQ-036).
	 *
	 * @param tokenTtl 재설정 토큰 유효 시간 (password-reset.token-ttl)
	 * @param rateLimit 같은 이메일의 재요청 간격 (password-reset.rate-limit)
	 */
	public record PasswordReset(
		@NotNull
		Duration tokenTtl,
		@NotNull
		Duration rateLimit) {
	}

	public record Member(
		@Positive
		int emailMax,
		@Valid @NotNull
		Length password,
		@Valid @NotNull
		Length nickname) {
	}

	/**
	 * 물품 등록·수정 입력 규칙 (REQ-006·007)
	 *
	 * @param nameMax 물품 이름 최대 글자 수 (item.name.max)
	 * @param descriptionMax 설명 최대 글자 수 (item.description.max)
	 * @param pricePerDay 일 대여료. 0원(무료) 또는 min~max (item.price-per-day)
	 * @param deposit 보증금. 0원 또는 min~max (item.deposit)
	 * @param itemPriceMax 물품 가격 상한, 0원부터 (item.item-price.max)
	 */
	public record Item(
		@Positive
		int nameMax,
		@Positive
		int descriptionMax,
		@Valid @NotNull
		Amount pricePerDay,
		@Valid @NotNull
		Amount deposit,
		@Positive
		int itemPriceMax,
		@Valid @NotNull
		Images images) {

		public record Images(@Positive
		int min, @Positive
		int max, @NotNull
		DataSize maxFileSize) {
		}

		/**
		 * 0원 또는 [min, max] 원. 1~(min-1)원을 막는 이유는 policies.md §1 물품 표 아래 참고
		 *
		 * @param min 0원이 아닐 때 최소 금액
		 * @param max 최대 금액
		 */
		public record Amount(
			@Positive
			int min,
			@Positive
			int max) {

			public boolean isAllowed(int amount) {
				return amount == 0 || (amount >= min && amount <= max);
			}
		}
	}

	/** 글자 수 범위 [min, max] (코드 포인트 기준) */
	public record Length(
		@Positive
		int min,
		@Positive
		int max) {
	}
}
