package com.team7.rental.review.repository;

import java.math.BigDecimal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.team7.rental.review.entity.TrustScoreEvent;

public interface TrustScoreEventRepository extends JpaRepository<TrustScoreEvent, Long> {

	/**
	 * 회원의 delta 합. 잠금 읽기(FOR SHARE)라 트랜잭션 스냅샷이 아니라 최신 커밋을 읽는다: 회원 행 락을 잡은 뒤 부르면 먼저 커밋한 다른 트랜잭션의 기록까지
	 * 합친다(일반 읽기는 같은 트랜잭션의 앞선 조회 시점 스냅샷을 볼 수 있다).
	 */
	@Query(value = "SELECT COALESCE(SUM(delta), 0) FROM trust_score_events WHERE member_id = :memberId FOR SHARE", nativeQuery = true)
	BigDecimal sumDeltaForShare(@Param("memberId")
	Long memberId);
}
