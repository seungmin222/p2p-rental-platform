package com.team7.rental.rental.service;

/**
 * 대여 흐름이 부르는 신뢰 점수 기록 (REQ-054). 구현은 후기·신뢰 도메인에 있어 rental이 review를 직접 알지 않는다.
 * 호출하는 쪽의 트랜잭션(대여 행 락 안)에 참여한다: 상태 전이와 점수 기록이 함께 커밋되거나 함께 롤백된다.
 */
public interface RentalTrustScorePort {

	/** 반납 요청·미반납 신고로 연체 일수가 정해졌을 때. 0일이면 아무것도 하지 않는다 */
	void recordOverdue(Long rentalId, Long renterId, int overdueDays);

	/** 결제 후(RESERVED) 시작일 전 제공자 단독 취소 */
	void recordOwnerCancel(Long rentalId, Long ownerId);
}
