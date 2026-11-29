package com.team7.rental.review.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.springframework.stereotype.Component;

import com.team7.rental.global.policy.PolicyProperties;
import com.team7.rental.review.entity.Satisfaction;

import lombok.RequiredArgsConstructor;

/** 신뢰 점수 가감 계산 (REQ-054, policies.md trust.*). 값은 모두 {@link PolicyProperties.Trust}에서 읽는다 */
@Component
@RequiredArgsConstructor
public class TrustScoreCalculator {

	private final PolicyProperties policyProperties;

	/** 후기 하나 = 만족도 가감 + min(칭찬 수 × complimentEach, complimentMaxPerReview) */
	public BigDecimal reviewDelta(Satisfaction satisfaction, int complimentCount) {
		PolicyProperties.Trust trust = policyProperties.trust();
		BigDecimal compliments = trust.complimentEach().multiply(BigDecimal.valueOf(complimentCount))
			.min(trust.complimentMaxPerReview());
		return satisfactionDelta(trust.review(), satisfaction).add(compliments);
	}

	/** 연체 한 건 = max(연체 일수 × overduePerDay, overdueMaxPerRental). 연체가 없으면(0일 이하) 0 */
	public BigDecimal overdueDelta(int overdueDays) {
		if (overdueDays <= 0) {
			return BigDecimal.ZERO;
		}
		PolicyProperties.Trust trust = policyProperties.trust();
		return trust.overduePerDay().multiply(BigDecimal.valueOf(overdueDays)).max(trust.overdueMaxPerRental());
	}

	public BigDecimal ownerCancelDelta() {
		return policyProperties.trust().ownerCancel();
	}

	/** 점수 = clamp(초기값 + Σdelta, minScore, maxScore). 칸마다 자르지 않고 합계를 한 번 자른다(trust.md "초기값 + Σdelta (범위 클램프)") */
	public BigDecimal score(BigDecimal deltaSum) {
		PolicyProperties.Trust trust = policyProperties.trust();
		return trust.initialScore().add(deltaSum).max(trust.minScore()).min(trust.maxScore())
			.setScale(1, RoundingMode.HALF_UP);
	}

	private static BigDecimal satisfactionDelta(PolicyProperties.Trust.Review review, Satisfaction satisfaction) {
		return switch (satisfaction) {
			case BEST -> review.best();
			case GOOD -> review.good();
			case BAD -> review.bad();
		};
	}
}
