package com.team7.rental.review.entity;

import java.math.BigDecimal;

import com.team7.rental.global.entity.BaseTimeEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 신뢰 점수 변화 한 건 (REQ-054, erd trust_score_events). 쌓기만 하고 고치지 않는다. 회원 점수는 clamp(초기값 + 이 행들의 delta 합)이다.
 * (member_id, reason, source_id)는 유니크라 같은 사건이 두 번 반영되지 않는다.
 */
@Getter
@Entity
@Table(name = "trust_score_events")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TrustScoreEvent extends BaseTimeEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(nullable = false)
	private Long memberId;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 30)
	private TrustScoreReason reason;

	@Column(nullable = false, precision = 4, scale = 1)
	private BigDecimal delta;

	@Column(nullable = false)
	private Long sourceId;

	public static TrustScoreEvent of(Long memberId, TrustScoreReason reason, BigDecimal delta, Long sourceId) {
		TrustScoreEvent event = new TrustScoreEvent();
		event.memberId = memberId;
		event.reason = reason;
		event.delta = delta;
		event.sourceId = sourceId;
		return event;
	}
}
