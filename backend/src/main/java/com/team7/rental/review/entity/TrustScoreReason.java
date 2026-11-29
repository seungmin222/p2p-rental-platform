package com.team7.rental.review.entity;

/**
 * 신뢰 점수 변화 사유 (REQ-054, docs/state-machines.md TrustScoreReason). source_id가 가리키는 대상이 사유마다 다르다.
 * 노쇼(REQ-062)·신고 확정(REQ-055)은 그 REQ를 구현할 때 값을 더한다.
 */
public enum TrustScoreReason {
	/** 받은 후기 (만족도 + 칭찬). source_id = reviews.id */
	REVIEW,
	/** 대여자 연체. 반납 요청·미반납 신고 때 연체 일수가 정해진다. source_id = rentals.id */
	OVERDUE,
	/** 제공자 사유 취소(결제 후 시작일 전 제공자 단독 취소). source_id = rentals.id */
	OWNER_CANCEL
}
