package com.team7.rental.review.service;

import java.math.BigDecimal;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team7.rental.member.service.MemberTrustScoreWriter;
import com.team7.rental.review.entity.Review;
import com.team7.rental.review.entity.TrustScoreEvent;
import com.team7.rental.review.entity.TrustScoreReason;
import com.team7.rental.review.repository.TrustScoreEventRepository;

import lombok.RequiredArgsConstructor;

/**
 * 신뢰 점수 기록 (REQ-054). 변화마다 trust_score_events에 한 행을 쌓고 회원 점수 캐시를 clamp(초기값 + Σdelta)로 다시 계산한다.
 * 원래 거래(후기 저장·취소·반납 요청)와 같은 트랜잭션에서 불러 함께 커밋·롤백된다(커밋 뒤 이벤트로 빼면 실패 시 기록이 빠진다).
 */
@Service
@RequiredArgsConstructor
public class TrustScoreService {

	private final TrustScoreEventRepository trustScoreEventRepository;
	private final TrustScoreCalculator trustScoreCalculator;
	private final MemberTrustScoreWriter memberTrustScoreWriter;

	/** 받은 후기 반영. 대상은 후기를 받은 회원(review.targetId) */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recordReview(Review review) {
		record(review.getTargetId(), TrustScoreReason.REVIEW,
			trustScoreCalculator.reviewDelta(review.getSatisfaction(), review.getCompliments().size()), review.getId());
	}

	/** 대여자 연체 반영. 연체 일수가 0이면 기록하지 않는다 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recordOverdue(Long rentalId, Long renterId, int overdueDays) {
		BigDecimal delta = trustScoreCalculator.overdueDelta(overdueDays);
		if (delta.signum() == 0) {
			return;
		}
		record(renterId, TrustScoreReason.OVERDUE, delta, rentalId);
	}

	/** 제공자 사유 취소 반영 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recordOwnerCancel(Long rentalId, Long ownerId) {
		record(ownerId, TrustScoreReason.OWNER_CANCEL, trustScoreCalculator.ownerCancelDelta(), rentalId);
	}

	// 회원 행 락 → 기록 INSERT → 잠금 읽기로 합계 → 캐시 갱신. (member, reason, source) 유니크라 같은 사건을 두 번 부르면 유니크 위반으로 롤백된다
	private void record(Long memberId, TrustScoreReason reason, BigDecimal delta, Long sourceId) {
		memberTrustScoreWriter.updateLocked(memberId, () -> {
			trustScoreEventRepository.saveAndFlush(TrustScoreEvent.of(memberId, reason, delta, sourceId));
			return trustScoreCalculator.score(trustScoreEventRepository.sumDeltaForShare(memberId));
		});
	}
}
