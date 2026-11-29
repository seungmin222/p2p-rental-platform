-- 신뢰 점수 변화 기록 (docs/erd.md trust_score_events, REQ-054)
-- members.trust_score는 clamp(초기값 + 이 테이블의 회원별 delta 합)으로 다시 계산할 수 있는 캐시다
CREATE TABLE trust_score_events (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    member_id  BIGINT       NOT NULL COMMENT '점수가 바뀐 회원',
    reason     VARCHAR(30)  NOT NULL COMMENT 'TrustScoreReason: REVIEW·OVERDUE·OWNER_CANCEL',
    delta      DECIMAL(4,1) NOT NULL COMMENT '가감 점수. 0.5 단위',
    source_id  BIGINT       NOT NULL COMMENT 'REVIEW면 reviews.id, 그 밖에는 rentals.id',
    created_at DATETIME(6)  NOT NULL,
    updated_at DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_trust_score_events_member_id_reason_source_id (member_id, reason, source_id),
    CONSTRAINT fk_trust_score_events_members FOREIGN KEY (member_id) REFERENCES members (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;
