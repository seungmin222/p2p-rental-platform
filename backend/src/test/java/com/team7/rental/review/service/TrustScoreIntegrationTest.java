package com.team7.rental.review.service;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;

import com.team7.rental.item.entity.Item;
import com.team7.rental.member.entity.Member;
import com.team7.rental.member.repository.MemberRepository;
import com.team7.rental.rental.entity.Rental;
import com.team7.rental.rental.entity.RentalStatus;
import com.team7.rental.rental.service.RentalInspectionTxService;
import com.team7.rental.review.dto.ReviewCreateRequest;
import com.team7.rental.review.entity.ComplimentType;
import com.team7.rental.review.entity.Satisfaction;
import com.team7.rental.review.entity.TrustScoreEvent;
import com.team7.rental.review.entity.TrustScoreReason;
import com.team7.rental.review.repository.TrustScoreEventRepository;
import com.team7.rental.support.IntegrationTestSupport;
import com.team7.rental.support.MemberItemFixture.VerifiedMember;
import com.team7.rental.support.RentalFixture;

/** 신뢰 점수 기록과 표시 (REQ-054) */
class TrustScoreIntegrationTest extends IntegrationTestSupport {

	private static final LocalDate START = LocalDate.of(2026, 11, 3);
	private static final LocalDate END = LocalDate.of(2026, 11, 5);

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MemberRepository memberRepository;

	@Autowired
	private TrustScoreEventRepository trustScoreEventRepository;

	@Autowired
	private ReviewService reviewService;

	@Autowired
	private RentalInspectionTxService rentalInspectionTxService;

	private Member owner;
	private Member renter;
	private Item item;

	@BeforeEach
	void setUp() {
		VerifiedMember verifiedOwner = fixture.createVerifiedMember();
		owner = verifiedOwner.member();
		renter = fixture.createVerifiedMember().member();
		item = fixture.createItem(verifiedOwner, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 12, 31)).item();
	}

	@Test
	@DisplayName("후기를 받으면 만족도 + 칭찬만큼 받은 회원 점수가 바뀌고 기록이 남는다. 작성자 점수는 그대로다")
	void review() {
		// given
		testClock.fixAt(LocalDateTime.of(2026, 11, 14, 10, 0));
		Rental rental = completed(LocalDateTime.of(2026, 11, 13, 10, 0));

		// when: BEST + 칭찬 2개 = +3
		reviewService.write(renter.getId(), rental.getId(), new ReviewCreateRequest(Satisfaction.BEST,
			List.of(ComplimentType.ON_TIME, ComplimentType.CLEAN_USE), null));
		reviewService.write(owner.getId(), rental.getId(), new ReviewCreateRequest(Satisfaction.BAD, List.of(),
			null));

		// then
		assertThat(scoreOf(owner)).isEqualByComparingTo("53.0");
		assertThat(scoreOf(renter)).isEqualByComparingTo("48.0");
		assertThat(trustScoreEventRepository.findAll()).extracting(TrustScoreEvent::getMemberId,
			TrustScoreEvent::getReason, TrustScoreEvent::getDelta)
			.containsExactlyInAnyOrder(tuple(owner.getId(), TrustScoreReason.REVIEW, new BigDecimal("3.0")),
				tuple(renter.getId(), TrustScoreReason.REVIEW, new BigDecimal("-2.0")));
	}

	@Test
	@DisplayName("연체 2일 반납 요청은 대여자 −6, 예정일 당일 반납은 기록이 없다")
	void overdueOnReturnRequest() {
		// given
		Rental overdue = rentalFixture.createRental(item, renter, RentalStatus.OVERDUE, START, END);
		Rental onTime = rentalFixture.createRental(item, renter, RentalStatus.RENTING, END.plusDays(3),
			END.plusDays(4));

		// when
		testClock.fixAt(END.plusDays(2).atTime(10, 0));
		rentalInspectionTxService.requestReturn(overdue.getId(), renter.getId(), RentalFixture.allChecked(), null,
			List.of("/files/inspections/a.jpg"));
		testClock.fixAt(END.plusDays(4).atTime(23, 0));
		rentalInspectionTxService.requestReturn(onTime.getId(), renter.getId(), RentalFixture.allChecked(), null,
			List.of("/files/inspections/b.jpg"));

		// then
		assertThat(scoreOf(renter)).isEqualByComparingTo("44.0");
		assertThat(trustScoreEventRepository.findAll()).singleElement()
			.satisfies(event -> {
				assertThat(event.getReason()).isEqualTo(TrustScoreReason.OVERDUE);
				assertThat(event.getSourceId()).isEqualTo(overdue.getId());
				assertThat(event.getDelta()).isEqualByComparingTo("-6");
			});
		assertThat(scoreOf(owner)).isEqualByComparingTo("50.0");
	}

	@Test
	@DisplayName("미반납 신고도 신고일 기준 연체 일수로 반영하고 건당 −10에서 멈춘다")
	void overdueOnLostReport() {
		// given: 예정일 + 8일 신고 → 8일 × −3 = −24 → −10
		Rental rental = rentalFixture.createRental(item, renter, RentalStatus.OVERDUE, START, END);
		testClock.fixAt(END.plusDays(8).atTime(10, 0));

		// when
		rentalInspectionTxService.reportLost(rental.getId(), owner.getId(), null);

		// then
		assertThat(scoreOf(renter)).isEqualByComparingTo("40.0");
	}

	@Test
	@DisplayName("제공자가 결제 후 시작일 전에 취소하면 제공자 −5, 결제 대기 취소·대여자 취소는 반영하지 않는다")
	void ownerCancel() throws Exception {
		// given
		testClock.fixAt(START.minusDays(5).atTime(10, 0));
		Rental reserved = rentalFixture.createRental(item, renter, RentalStatus.RESERVED, START, END);
		paymentFixture.createApproved(reserved);
		Rental pending = rentalFixture.createPendingPayment(item, renter, START.plusDays(10), START.plusDays(11),
			START.minusDays(5).atTime(10, 10));
		Rental byRenter = rentalFixture.createRental(item, renter, RentalStatus.RESERVED, START.plusDays(20),
			START.plusDays(21));

		// when
		cancel(owner, reserved).andExpect(status().isOk());
		cancel(owner, pending).andExpect(status().isOk());
		cancel(renter, byRenter).andExpect(status().isOk());

		// then
		assertThat(scoreOf(owner)).isEqualByComparingTo("45.0");
		assertThat(scoreOf(renter)).isEqualByComparingTo("50.0");
		assertThat(trustScoreEventRepository.findAll()).singleElement()
			.satisfies(event -> {
				assertThat(event.getReason()).isEqualTo(TrustScoreReason.OWNER_CANCEL);
				assertThat(event.getSourceId()).isEqualTo(reserved.getId());
			});
	}

	@Test
	@DisplayName("점수는 0~100 범위로 자르고, 기록 합계로 다시 계산할 수 있다")
	void clampedAndRecomputable() {
		// given: 이미 −45 기록이 있는 대여자(점수 5.0)
		jdbcTemplate.update("INSERT INTO trust_score_events (member_id, reason, delta, source_id, created_at, "
			+ "updated_at) VALUES (?, 'OVERDUE', -45.0, 999999, NOW(6), NOW(6))", renter.getId());
		Rental rental = rentalFixture.createRental(item, renter, RentalStatus.OVERDUE, START, END);
		testClock.fixAt(END.plusDays(3).atTime(10, 0));

		// when: −9 → 50 − 54 = −4 → 0
		rentalInspectionTxService.requestReturn(rental.getId(), renter.getId(), RentalFixture.allChecked(), null,
			List.of("/files/inspections/a.jpg"));

		// then
		assertThat(scoreOf(renter)).isEqualByComparingTo("0.0");
		BigDecimal sum = jdbcTemplate.queryForObject(
			"SELECT SUM(delta) FROM trust_score_events WHERE member_id = ?", BigDecimal.class, renter.getId());
		assertThat(sum).isEqualByComparingTo("-54");
	}

	@Test
	@DisplayName("프로필에 신뢰 점수와 칭찬 항목별 횟수(모든 항목, 없으면 0)를, 물품 상세 제공자 요약에 신뢰 점수를 보여 준다")
	void display() throws Exception {
		// given
		testClock.fixAt(LocalDateTime.of(2026, 11, 14, 10, 0));
		Rental rental = completed(LocalDateTime.of(2026, 11, 13, 10, 0));
		reviewService.write(renter.getId(), rental.getId(), new ReviewCreateRequest(Satisfaction.GOOD,
			List.of(ComplimentType.AS_DESCRIBED), null));

		// when, then
		mockMvc.perform(get("/api/members/{id}", owner.getId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.trustScore").value(51.5))
			.andExpect(jsonPath("$.data.complimentCounts.length()").value(3))
			.andExpect(jsonPath("$.data.complimentCounts[0].type").value("ON_TIME"))
			.andExpect(jsonPath("$.data.complimentCounts[0].count").value(0))
			.andExpect(jsonPath("$.data.complimentCounts[1].type").value("AS_DESCRIBED"))
			.andExpect(jsonPath("$.data.complimentCounts[1].count").value(1));
		mockMvc.perform(get("/api/items/{itemId}", item.getId()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.data.owner.trustScore").value(51.5));
	}

	private Rental completed(LocalDateTime completedAt) {
		Rental rental = rentalFixture.createRental(item, renter, RentalStatus.COMPLETED, START, END);
		jdbcTemplate.update("UPDATE rentals SET completed_at = ? WHERE id = ?", completedAt, rental.getId());
		return rental;
	}

	private org.springframework.test.web.servlet.ResultActions cancel(Member member, Rental rental) throws Exception {
		return mockMvc.perform(patch("/api/rentals/{id}/cancel", rental.getId())
			.header(HttpHeaders.AUTHORIZATION, bearerToken(member.getId()))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\": \"SCHEDULE_CHANGE\"}"));
	}

	private BigDecimal scoreOf(Member member) {
		return memberRepository.findById(member.getId()).orElseThrow().getTrustScore();
	}
}
