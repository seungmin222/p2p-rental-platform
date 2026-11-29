# chore/query-index-single 결정 기록

## 요약
- API·앱 코드·마이그레이션 변경 없음. 측정만 했다. 결과는 `docs/experiments/query-index.md` "결과: 단건 조회"에 있고, "결과: 대표 쿼리" 표 값도 새 웜 중앙값으로 바꿨다.
- 새 파일: `scripts/load/query-index/run-single.sh`(구성 전환·콜드 재시작·웜 반복·EXPLAIN), `bench-queries.mjs`(측정 SQL 생성), `summarize-single.mjs`(표). `gen-queries.mjs`는 `buildQueries()`를 내보내고, 검색 짝 쿼리 `search_cat_price_list`·`search_period_count`를 더했다.
- 결론: V22 유지. 30만·768MB S2+F3의 검색 요청(목록+개수) 단건은 웜 59~383ms, 콜드 0.31~1.07s다. k6 p95 2.4s의 대부분은 동시 실행 대기로 본다(추론). 요청 시간의 50~97%가 개수 쿼리이고, 최대는 기간+대여 가능 개수 362ms(AVAILABLE 288,000행 전부)다.
- **기준값 위치**(`feat/item-search-count` 전후 비교용): `query-index.md`의 "검색 요청 한 번 (목록 + 개수, ms)" 표. 조건은 `gen-queries.mjs`에 고정돼 있고, 재현은 "재현"의 `run-single.sh` 블록이다.
- 남은 일: 개수 쿼리 상한·캐시(`feat/item-search-count`). 조건을 겹친 요청(키워드+기간)과 k6 중 DB CPU 사용률은 재지 않았다. 부하 DB는 3만·V22 상태로 끝났다(30만이 필요하면 다시 시드한다).

## 결정
- **D-query-index-single-01** [사용자] 쿼리를 하나씩 실행하는 단건 기준으로 잰다. 콜드는 측정 단위(피드 쿼리 1개, 또는 검색 목록+개수 한 쌍)마다 mysql을 재시작해 1회 잰다. 웜은 예열 3회 뒤 20회(예열 마지막 회가 2초를 넘으면 10회)를 재서 중앙값·최소·p95를 적는다. 시간은 `performance_schema.events_statements_history.TIMER_WAIT` 기준이고, EXPLAIN ANALYZE는 인덱스·행 수 확인용으로 1회만 돌린다. 구성은 ALTER가 적은 순서로 돈다. 동시 100명 k6에 섞인 대기·경합을 빼고, mysql CLI 경과(10ms 단위)보다 정밀하게 재려는 것이다. 승인: 프로젝트 스레드 계획 결정 카드 "승인 (쿼리 추가, 행 둘 다)".
  - 위치: scripts/load/query-index/run-single.sh, scripts/load/query-index/bench-queries.mjs, scripts/load/query-index/summarize-single.mjs
- **D-query-index-single-02** [사용자] 대표 쿼리에 `search_cat_price_list`·`search_period_count`를 더해 검색 요청마다 목록·개수 짝을 맞춘다. 첫 쪽이 꽉 차면 앱이 두 쿼리를 함께 보내므로(`PageableExecutionUtils`), 짝이 있어야 "요청 한 번" 합계를 낼 수 있다. 기존 8개 쿼리의 SQL은 그대로다. 승인: 같은 결정 카드.
  - 위치: gen-queries.mjs#buildQueries
- **D-query-index-single-03** [사용자] `docs/git-workflow.md` §2에 이 브랜치 행과, 빠져 있던 `chore/query-index-experiment` 행을 함께 넣는다. 승인: 같은 결정 카드.
- **D-query-index-single-04** [에이전트] 콜드를 만드는 수단은 계획과 다르게 구현했다. `innodb_buffer_pool_load_at_startup`은 읽기 전용이라 SET PERSIST가 안 되므로(오류 1238), `dump_at_shutdown=OFF`를 PERSIST하고 `ib_buffer_pool` 파일을 지운 뒤 재시작한다. 768MB도 재시작 뒤 SET GLOBAL로 키우지 않고 `SET PERSIST_ONLY innodb_buffer_pool_size`로 시작 크기를 정했다. 온라인 크기 조정이 측정과 겹치지 않게 하려는 것이다. 끝나면 `reset`으로 되돌린다.
  - 위치: run-single.sh#restart_cold
- **D-query-index-single-05** [에이전트] 디스크 읽기는 `Innodb_pages_read` 차이로 센다. 처음 쓴 `Innodb_buffer_pool_reads`는 미리 읽기(read-ahead)를 빼서 콜드 값이 실제보다 작게 나왔다. 그래서 첫 시도(30만 V22) 결과를 버리고 전 구성을 다시 쟀다.
  - 위치: bench-queries.mjs
- **D-query-index-single-06** [에이전트] 30만 → 3만 전환은 재시드 대신 id 30001 이상을 지우고 `OPTIMIZE TABLE`로 했다. 시드 가드 때문에 재시드하려면 볼륨 삭제와 앱 Flyway 기동이 필요하다. 물품 행은 id만으로 정해져 3만 시드와 같은 행이 된다. 부하 DB가 30만·V22 상태였으므로 30만부터 쟀다(30만: F2S0→S1→F0→F1→V22, 3만: V22→F2S0→S1→F0→F1, 끝에 V22로 되돌림).
  - 위치: run-single.sh#shrink30k
- **D-query-index-single-07** [에이전트] 기존 "결과: EXPLAIN ANALYZE" 표는 "결과: 대표 쿼리"로 이름을 바꾸고, 겹치는 값을 새 웜 중앙값으로 바꿨다. F4 열만 예전 EXPLAIN 1회 값으로 두고 그렇게 표시했다. 두 값을 나란히 두면 같은 쿼리에 숫자가 둘이라 헷갈리고, 1회 값은 계측 부담이 섞여 대표값으로 약하다.
- **D-query-index-single-08** [에이전트] 리뷰 지적에 따라 `innodb_flush_method`를 부하 mysql에서 조회해(O_DIRECT) 문서에 적고, `run-single.sh`가 측정 시작 때 값을 출력·`settings.txt`에 기록하게 했다. 측정 방법 표의 대여 삭제 단계는 `clean-rentals` 하위 명령으로 재현 가능하게 했다. 값이 O_DIRECT가 아니면 한계 문구를 고쳐야 하므로 기록으로 남긴다.
  - 위치: run-single.sh#clean-rentals
