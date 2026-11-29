package com.team7.rental.member.service;

import java.math.BigDecimal;
import java.util.function.Supplier;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team7.rental.member.entity.Member;
import com.team7.rental.member.repository.MemberRepository;

import lombok.RequiredArgsConstructor;

/**
 * 회원 신뢰 점수 캐시 갱신 (REQ-054). 점수 기록(review 도메인 TrustScoreService)이 호출하는 쪽의 쓰기 트랜잭션 안에서 부른다.
 */
@Service
@RequiredArgsConstructor
public class MemberTrustScoreWriter {

	private final MemberRepository memberRepository;

	/**
	 * 회원 행을 잠그고(FOR UPDATE) {@code recordAndScore}를 부른 뒤 돌려받은 점수로 바꾼다. 같은 회원의 점수 변화가 한 줄로 서서, 기록과 합계 사이에 다른
	 * 기록이 끼지 않는다.
	 *
	 * @param recordAndScore 락 안에서 변화를 기록하고 새 점수를 계산한다
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void updateLocked(Long memberId, Supplier<BigDecimal> recordAndScore) {
		Member member = memberRepository.findForUpdate(memberId)
			.orElseThrow(() -> new IllegalStateException("회원 참조 오류: memberId=" + memberId));
		member.changeTrustScore(recordAndScore.get());
	}
}
