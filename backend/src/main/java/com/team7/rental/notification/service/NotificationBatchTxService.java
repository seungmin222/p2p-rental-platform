package com.team7.rental.notification.service;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.team7.rental.notification.dto.NotificationResponse;

import lombok.RequiredArgsConstructor;

/**
 * 알림 여러 건을 한 트랜잭션·한 INSERT 문장으로 저장한다. JPA IDENTITY는 JDBC 배치가 안 되므로 JdbcTemplate으로 다건 VALUES를 쓴다.
 * <p>
 * 중복 방지: ① 묶음 안의 같은 (member_id, event_id)는 먼저 온 것만 남기고 ② 이미 저장된 키는 조회 한 번으로 빼고 ③ 남은 것만 INSERT한다.
 * 그 사이 다른 서버가 같은 키를 넣으면 INSERT가 유니크 위반으로 실패하고, 그 묶음은 호출하는 쪽({@link NotificationBatchWriter})이 한 건씩
 * 다시 저장한다. INSERT IGNORE·ON DUPLICATE KEY는 쓰지 않는다(NotificationTxService 주석과 같은 까닭).
 * 항상 새 트랜잭션이다(REQUIRES_NEW). AFTER_COMMIT 콜백에서 직접 불려도 끝난 트랜잭션에 참여하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class NotificationBatchTxService {

	private final JdbcTemplate jdbcTemplate;
	private final Clock clock;

	/** 새로 저장한 알림만 돌려준다(저장된 순서). 중복이었던 것은 빠진다 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public List<SavedNotification> insertBatch(List<NotificationCommand> commands) {
		List<NotificationCommand> unique = removeDuplicatesInBatch(commands);
		List<NotificationCommand> fresh = removeExisting(unique);
		if (fresh.isEmpty()) {
			return List.of();
		}
		LocalDateTime now = LocalDateTime.now(clock);
		List<String> contents = fresh.stream().map(c -> NotificationContentTemplate.contentOf(c.type())).toList();
		List<Long> ids = insert(fresh, contents, now);
		List<SavedNotification> saved = new ArrayList<>(fresh.size());
		for (int i = 0; i < fresh.size(); i++) {
			NotificationCommand c = fresh.get(i);
			saved.add(new SavedNotification(c.memberId(), new NotificationResponse(ids.get(i), c.type(),
				contents.get(i), c.targetType(), c.targetId(), false, now)));
		}
		return saved;
	}

	private static List<NotificationCommand> removeDuplicatesInBatch(List<NotificationCommand> commands) {
		Map<String, NotificationCommand> unique = new LinkedHashMap<>();
		for (NotificationCommand c : commands) {
			unique.putIfAbsent(c.memberId() + "|" + c.eventId(), c);
		}
		return new ArrayList<>(unique.values());
	}

	private List<NotificationCommand> removeExisting(List<NotificationCommand> commands) {
		StringBuilder sql = new StringBuilder("SELECT member_id, event_id FROM notifications WHERE ");
		List<Object> args = new ArrayList<>();
		for (int i = 0; i < commands.size(); i++) {
			sql.append(i == 0 ? "" : " OR ").append("(member_id = ? AND event_id = ?)");
			args.add(commands.get(i).memberId());
			args.add(commands.get(i).eventId());
		}
		Set<String> existing = new HashSet<>();
		jdbcTemplate.query(sql.toString(), rs -> {
			existing.add(rs.getLong(1) + "|" + rs.getString(2));
		}, args.toArray());
		return commands.stream().filter(c -> !existing.contains(c.memberId() + "|" + c.eventId())).toList();
	}

	private List<Long> insert(List<NotificationCommand> commands, List<String> contents, LocalDateTime now) {
		StringBuilder sql = new StringBuilder("INSERT INTO notifications "
			+ "(member_id, type, content, target_type, target_id, event_id, is_read, created_at, updated_at) VALUES ");
		for (int i = 0; i < commands.size(); i++) {
			sql.append(i == 0 ? "" : ",").append("(?,?,?,?,?,?,FALSE,?,?)");
		}
		GeneratedKeyHolder keys = new GeneratedKeyHolder();
		jdbcTemplate.update(connection -> {
			PreparedStatement ps = connection.prepareStatement(sql.toString(), Statement.RETURN_GENERATED_KEYS);
			int p = 1;
			for (int i = 0; i < commands.size(); i++) {
				NotificationCommand c = commands.get(i);
				ps.setLong(p++, c.memberId());
				ps.setString(p++, c.type().name());
				ps.setString(p++, contents.get(i));
				ps.setString(p++, c.targetType().name());
				ps.setLong(p++, c.targetId());
				ps.setString(p++, c.eventId());
				ps.setObject(p++, now);
				ps.setObject(p++, now);
			}
			return ps;
		}, keys);
		List<Long> ids = keys.getKeyList()
			.stream()
			.map(row -> ((Number)row.values().iterator().next()).longValue())
			.toList();
		if (ids.size() != commands.size()) {
			throw new IllegalStateException(
				"Generated keys mismatch: expected=" + commands.size() + ", actual=" + ids.size());
		}
		return ids;
	}

	/** 저장된 알림과 받는 회원 */
	public record SavedNotification(Long memberId, NotificationResponse notification) {
	}
}
