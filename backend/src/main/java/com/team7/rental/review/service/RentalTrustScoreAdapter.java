package com.team7.rental.review.service;

import org.springframework.stereotype.Component;

import com.team7.rental.rental.service.RentalTrustScorePort;

import lombok.RequiredArgsConstructor;

/** {@link RentalTrustScorePort} 구현 (REQ-054). 대여 트랜잭션 안에서 {@link TrustScoreService}로 넘긴다 */
@Component
@RequiredArgsConstructor
public class RentalTrustScoreAdapter implements RentalTrustScorePort {

	private final TrustScoreService trustScoreService;

	@Override
	public void recordOverdue(Long rentalId, Long renterId, int overdueDays) {
		trustScoreService.recordOverdue(rentalId, renterId, overdueDays);
	}

	@Override
	public void recordOwnerCancel(Long rentalId, Long ownerId) {
		trustScoreService.recordOwnerCancel(rentalId, ownerId);
	}
}
