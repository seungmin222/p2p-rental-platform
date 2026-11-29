package com.team7.rental.global.lock.experiment;

import static org.assertj.core.api.Assertions.*;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.team7.rental.global.error.BusinessException;
import com.team7.rental.global.error.ErrorCode;
import com.team7.rental.global.lock.RedissonRentalLockStrategy;
import com.team7.rental.global.policy.PolicyProperties;
import com.team7.rental.item.entity.Item;
import com.team7.rental.item.service.ItemQueryService;
import com.team7.rental.member.entity.Member;
import com.team7.rental.member.service.MemberRegionQueryService;
import com.team7.rental.rental.dto.RentalCreateRequest;
import com.team7.rental.rental.repository.RentalRepository;
import com.team7.rental.rental.service.RentalQueryService;
import com.team7.rental.rental.service.RentalReservationTxService;
import com.team7.rental.rental.service.RentalService;
import com.team7.rental.support.IntegrationTestSupport;

/**
 * Redisson + 2차 방어 조합(REDISSON_OPTIMISTIC·REDISSON_PESSIMISTIC_ITEM)의 전제 확인(docs/experiments/concurrency.md).
 * ① 락 획득 → 트랜잭션 시작 → 커밋(또는 롤백) → 락 해제 순서. ② 같은 기간 동시 예약이 1건만 성공하고, 락이 줄을 세우므로 version 충돌·교착
 * (COMMON_CONCURRENT_UPDATE)이 없다.
 * <p>
 * 실험 프로퍼티로 컨텍스트를 새로 띄우지 않으려고, 기본 컨텍스트의 빈으로 실험 전략과 RentalService를 직접 만든다. OPTIMISTIC 계열이
 * 쓰는 items.version은 운영 스키마에 없으므로(부하 DB 전용 schema.sql) 테스트 동안만 컬럼을 더했다가 지운다.
 */
class ExperimentRedissonComboIntegrationTest extends IntegrationTestSupport {

	private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 28, 10, 0);
	private static final LocalDate START = LocalDate.of(2026, 11, 3);
	private static final LocalDate END = LocalDate.of(2026, 11, 5);
	private static final int REQUESTS = 10;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private RedissonRentalLockStrategy redissonRentalLockStrategy;

	@Autowired
	private RedissonClient redissonClient;

	@Autowired
	private PolicyProperties policyProperties;

	@Autowired
	private RentalReservationTxService rentalReservationTxService;

	@Autowired
	private RentalQueryService rentalQueryService;

	@Autowired
	private ItemQueryService itemQueryService;

	@Autowired
	private MemberRegionQueryService memberRegionQueryService;

	@Autowired
	private Clock clock;

	@Autowired
	private RentalRepository rentalRepository;

	private Item item;
	private final List<Member> renters = new ArrayList<>();

	@BeforeEach
	void setUp() {
		addItemVersionColumn();
		testClock.fixAt(NOW);
		item = fixture.createItem(fixture.createVerifiedMember(), LocalDate.of(2026, 11, 1),
			LocalDate.of(2026, 11, 30)).item();
		for (int i = 0; i < REQUESTS; i++) {
			renters.add(fixture.createVerifiedMember().member());
		}
	}

	@AfterEach
	void dropItemVersionColumn() {
		if (itemVersionColumnExists()) {
			jdbcTemplate.execute("ALTER TABLE items DROP COLUMN version");
		}
	}

	@ParameterizedTest
	@EnumSource(value = ExperimentLockMode.class, names = {"REDISSON_OPTIMISTIC", "REDISSON_PESSIMISTIC_ITEM"})
	@DisplayName("Redisson 락 안에서 트랜잭션이 열리고, 커밋이 끝난 뒤에 락이 풀린다")
	void lockWrapsTransaction(ExperimentLockMode mode) {
		// given
		ExperimentRentalLockStrategy strategy = strategy(mode);
		AtomicBoolean lockedAtCommit = new AtomicBoolean(false);
		AtomicBoolean committed = new AtomicBoolean(false);

		// when
		strategy.executeWithItemLock(item.getId(), () -> {
			assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isTrue();
			assertThat(itemLocked()).isTrue();
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					committed.set(true);
					lockedAtCommit.set(itemLocked());
				}
			});
			return null;
		});

		// then
		assertThat(committed).isTrue();
		assertThat(lockedAtCommit).isTrue();
		assertThat(itemLocked()).isFalse();
	}

	@ParameterizedTest
	@EnumSource(value = ExperimentLockMode.class, names = {"REDISSON_OPTIMISTIC", "REDISSON_PESSIMISTIC_ITEM"})
	@DisplayName("작업이 예외를 던지면 롤백이 끝날 때까지 락을 쥐고 있다가, 끝난 뒤에 락이 풀린다")
	void lockWrapsRollback(ExperimentLockMode mode) {
		// given
		ExperimentRentalLockStrategy strategy = strategy(mode);
		AtomicBoolean lockedAtRollback = new AtomicBoolean(false);
		AtomicBoolean rolledBack = new AtomicBoolean(false);
		IllegalStateException failure = new IllegalStateException("task failed");

		// when
		Throwable thrown = catchThrowable(() -> strategy.executeWithItemLock(item.getId(), () -> {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCompletion(int status) {
					rolledBack.set(status == STATUS_ROLLED_BACK);
					lockedAtRollback.set(itemLocked());
				}
			});
			throw failure;
		}));

		// then
		assertThat(thrown).isSameAs(failure);
		assertThat(rolledBack).isTrue();
		assertThat(lockedAtRollback).isTrue();
		assertThat(itemLocked()).isFalse();
	}

	@ParameterizedTest
	@EnumSource(value = ExperimentLockMode.class, names = {"REDISSON_OPTIMISTIC", "REDISSON_PESSIMISTIC_ITEM"})
	@DisplayName("같은 기간 동시 예약 10건 중 1건만 성공하고 나머지는 기간 충돌이며 동시 수정(version 충돌·교착)은 없다")
	void onlyOneSucceedsWithoutConcurrentUpdate(ExperimentLockMode mode) throws InterruptedException {
		// given
		RentalService rentalService = new RentalService(strategy(mode), rentalReservationTxService,
			rentalQueryService, itemQueryService, memberRegionQueryService, policyProperties, clock);
		ExecutorService executor = Executors.newFixedThreadPool(REQUESTS);
		CountDownLatch ready = new CountDownLatch(REQUESTS);
		CountDownLatch start = new CountDownLatch(1);
		CountDownLatch done = new CountDownLatch(REQUESTS);
		AtomicInteger successCount = new AtomicInteger();
		AtomicInteger conflictCount = new AtomicInteger();
		ConcurrentLinkedQueue<Throwable> failures = new ConcurrentLinkedQueue<>();

		// when
		try {
			for (Member renter : renters) {
				executor.submit(() -> {
					ready.countDown();
					try {
						start.await();
						rentalService.create(renter.getId(), new RentalCreateRequest(item.getId(), START, END));
						successCount.incrementAndGet();
					} catch (BusinessException e) {
						if (e.getErrorCode() == ErrorCode.RENTAL_PERIOD_CONFLICT) {
							conflictCount.incrementAndGet();
						} else {
							failures.add(e);
						}
					} catch (Throwable e) {
						failures.add(e);
					} finally {
						done.countDown();
					}
				});
			}
			ready.await();
			start.countDown();
			assertThat(done.await(60, TimeUnit.SECONDS)).isTrue();
		} finally {
			executor.shutdownNow();
		}

		// then: COMMON_CONCURRENT_UPDATE 등 다른 오류가 있으면 failures에 남는다
		assertThat(failures).isEmpty();
		assertThat(successCount.get()).isEqualTo(1);
		assertThat(conflictCount.get()).isEqualTo(REQUESTS - 1);
		assertThat(rentalRepository.count()).isEqualTo(1);
		if (mode == ExperimentLockMode.REDISSON_OPTIMISTIC) {
			Long version = jdbcTemplate.queryForObject("SELECT version FROM items WHERE id = ?", Long.class,
				item.getId());
			assertThat(version).isEqualTo(1L);
		}
	}

	private ExperimentRentalLockStrategy strategy(ExperimentLockMode mode) {
		return new ExperimentRentalLockStrategy(mode, Isolation.READ_COMMITTED, 0, transactionManager, jdbcTemplate,
			redissonRentalLockStrategy, policyProperties);
	}

	private boolean itemLocked() {
		return redissonClient.getLock("lock:item:" + item.getId()).isLocked();
	}

	private void addItemVersionColumn() {
		if (!itemVersionColumnExists()) {
			jdbcTemplate.execute("ALTER TABLE items ADD COLUMN version BIGINT NOT NULL DEFAULT 0");
		}
	}

	private boolean itemVersionColumnExists() {
		Integer count = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'items'"
				+ " AND COLUMN_NAME = 'version'",
			Integer.class);
		return count != null && count > 0;
	}
}
