package com.team7.rental.review.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.team7.rental.global.policy.PolicyProperties;
import com.team7.rental.review.entity.Satisfaction;

/** 신뢰 점수 산정 (REQ-054, policies.md trust.*). 정책 값은 yml과 같게 둔다 */
class TrustScoreCalculatorTest {

	private final TrustScoreCalculator calculator = new TrustScoreCalculator(policy());

	@Test
	@DisplayName("후기는 BEST +2, GOOD +1, BAD −2에 칭찬 1개당 +0.5를 더하고 칭찬 가산은 후기당 +1.5까지다")
	void reviewDelta() {
		assertThat(calculator.reviewDelta(Satisfaction.BEST, 0)).isEqualByComparingTo("2");
		assertThat(calculator.reviewDelta(Satisfaction.GOOD, 1)).isEqualByComparingTo("1.5");
		assertThat(calculator.reviewDelta(Satisfaction.BAD, 2)).isEqualByComparingTo("-1");
		assertThat(calculator.reviewDelta(Satisfaction.BEST, 3)).isEqualByComparingTo("3.5");
		assertThat(calculator.reviewDelta(Satisfaction.BEST, 4)).isEqualByComparingTo("3.5");
	}

	@Test
	@DisplayName("연체는 1일당 −3이고 건당 −10에서 멈춘다. 0일이면 0이다")
	void overdueDelta() {
		assertThat(calculator.overdueDelta(0)).isEqualByComparingTo("0");
		assertThat(calculator.overdueDelta(1)).isEqualByComparingTo("-3");
		assertThat(calculator.overdueDelta(3)).isEqualByComparingTo("-9");
		assertThat(calculator.overdueDelta(4)).isEqualByComparingTo("-10");
		assertThat(calculator.overdueDelta(30)).isEqualByComparingTo("-10");
	}

	@Test
	@DisplayName("제공자 사유 취소는 −5다")
	void ownerCancelDelta() {
		assertThat(calculator.ownerCancelDelta()).isEqualByComparingTo("-5");
	}

	@Test
	@DisplayName("점수는 50 + Σdelta를 0~100으로 자른 값이고 소수 한 자리다")
	void scoreClamped() {
		assertThat(calculator.score(BigDecimal.ZERO)).isEqualTo(new BigDecimal("50.0"));
		assertThat(calculator.score(new BigDecimal("2.5"))).isEqualTo(new BigDecimal("52.5"));
		assertThat(calculator.score(new BigDecimal("60"))).isEqualTo(new BigDecimal("100.0"));
		assertThat(calculator.score(new BigDecimal("-75"))).isEqualTo(new BigDecimal("0.0"));
	}

	@Test
	@DisplayName("합계를 한 번 자르므로 상한에 닿은 뒤의 감점은 넘친 가산부터 상쇄한다")
	void clampOnTotalNotPerEvent() {
		// 50 + 60 − 5 = 105 → 100. 매번 자르면 95가 된다
		assertThat(calculator.score(new BigDecimal("55"))).isEqualTo(new BigDecimal("100.0"));
	}

	private static PolicyProperties policy() {
		PolicyProperties policy = mock(PolicyProperties.class);
		when(policy.trust()).thenReturn(new PolicyProperties.Trust(new BigDecimal("50.0"), BigDecimal.ZERO,
			new BigDecimal("100"), new PolicyProperties.Trust.Review(new BigDecimal("2"), BigDecimal.ONE,
				new BigDecimal("-2")),
			new BigDecimal("0.5"), new BigDecimal("1.5"), new BigDecimal("-3"),
			new BigDecimal("-10"), new BigDecimal("-5")));
		return policy;
	}
}
