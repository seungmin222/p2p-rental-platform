package com.team7.rental.review.event;

/**
 * 후기가 저장됐다 (REQ-034). 커밋 뒤 상대에게 REVIEW_RECEIVED 알림을 보낸다. 신뢰 점수(REQ-054)는 이 이벤트가 아니라 저장과 같은 트랜잭션에서
 * {@link com.team7.rental.review.service.TrustScoreService}가 기록한다(커밋 뒤에 쌓으면 실패 시 기록이 빠진다).
 *
 * @param targetId 후기를 받은 회원
 */
public record ReviewWrittenEvent(Long reviewId, Long rentalId, Long writerId, Long targetId) {
}
