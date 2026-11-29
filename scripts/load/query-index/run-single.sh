#!/usr/bin/env bash
# 단건 조회 측정(chore/query-index-single). 부하 compose의 mysql만 띄운 상태에서 저장소 루트에서 실행한다(Git Bash 가능).
# 사용:
#   scripts/load/query-index/run-single.sh <data> <state> [bp...]   # 예: run-single.sh 300k V22 128 768
#   scripts/load/query-index/run-single.sh shrink30k                 # 30만 시드를 3만 시드와 같은 행(id 1..30000)으로 줄인다
#   scripts/load/query-index/run-single.sh set <state>                # 인덱스만 state로 맞춘다(측정 없음)
#   scripts/load/query-index/run-single.sh clean-rentals             # 앞선 시나리오가 남긴 대여(id > 100000)를 지운다
#   scripts/load/query-index/run-single.sh reset                     # 이 스크립트가 SET PERSIST한 서버 변수를 되돌린다
# state: V22(F3+FULLTEXT, 피드 F3·검색 S2+F3) | F2S0(F2, 피드 F2·검색 S0) | S1(F2+(status,lat,lng), 검색) | F0(피드 인덱스 없음) | F1((status), 피드)
# 순서: 인덱스를 state로 맞춤 → ANALYZE TABLE items → 버퍼 풀 크기마다 [측정 단위마다 mysql 재시작 후 콜드 1회] → 웜 반복 → EXPLAIN ANALYZE
# 콜드: 덤프를 끄고(SET PERSIST) 덤프 파일을 지운 뒤 재시작해 빈 버퍼 풀로 시작한다. innodb_flush_method=O_DIRECT라 OS 페이지 캐시도 거치지 않는다.
# 웜: 예열 3회 뒤 20회(예열 마지막 회가 2초를 넘으면 10회). 원본 줄은 scripts/load/results/query-index-single/에 쌓이고
#     summarize-single.mjs가 표로 만든다.
set -euo pipefail
export MSYS_NO_PATHCONV=1
cd "$(dirname "$0")/../../.."

DC=(docker compose -f infra/docker-compose.load.yml)
OUT=scripts/load/results/query-index-single
TMP="${TMPDIR:-/tmp}/query-index-single"
mkdir -p "$OUT" "$TMP"
BENCH=scripts/load/query-index/bench-queries.mjs

sql() { "${DC[@]}" exec -T mysql mysql -uroot -proot --default-character-set=utf8mb4 -N -B rental_load "$@" 2> >(grep -v 'Using a password' >&2); }

wait_mysql() {
	for _ in $(seq 1 60); do
		if "${DC[@]}" exec -T mysql mysqladmin ping -uroot -proot >/dev/null 2>&1; then return 0; fi
		sleep 1
	done
	echo "mysql이 뜨지 않는다" >&2
	return 1
}

restart_cold() { # $1 = 버퍼 풀 MB
	sql -e "SET PERSIST innodb_buffer_pool_dump_at_shutdown=OFF; SET PERSIST_ONLY innodb_buffer_pool_size=$(($1 * 1024 * 1024));"
	# load_at_startup은 PERSIST할 수 없어(읽기 전용) 덤프 파일을 지운다. 파일이 없으면 시작 때 아무것도 읽지 않는다
	"${DC[@]}" exec -T mysql rm -f /var/lib/mysql/ib_buffer_pool
	"${DC[@]}" restart mysql >/dev/null 2>&1
	wait_mysql
	local got
	got=$(sql -e "SELECT @@innodb_buffer_pool_size DIV 1048576")
	[[ "$got" == "$1" ]] || { echo "버퍼 풀이 ${1}MB가 아니다: $got" >&2; return 1; }
	sql -e "SELECT variable_value FROM performance_schema.global_status WHERE variable_name='Innodb_buffer_pool_pages_data'" | awk -v bp="$1" '{print "  재시작 뒤 버퍼 풀 데이터 페이지: " $1 " (" bp "MB)"}'
}

# 인덱스 이름 → 정의
declare -A DEF=(
	[idx_items_status_bumped_at_id]="ADD INDEX idx_items_status_bumped_at_id (status, bumped_at DESC, id DESC)"
	[idx_items_status_bumped_at_id_latitude_longitude]="ADD INDEX idx_items_status_bumped_at_id_latitude_longitude (status, bumped_at DESC, id DESC, latitude, longitude)"
	[idx_items_status]="ADD INDEX idx_items_status (status)"
	[idx_items_status_latitude_longitude]="ADD INDEX idx_items_status_latitude_longitude (status, latitude, longitude)"
	[idx_items_name_description]="ADD FULLTEXT INDEX idx_items_name_description (name, description) WITH PARSER ngram"
)

set_state() { # $1 = state
	local want
	case "$1" in
	V22) want="idx_items_status_bumped_at_id_latitude_longitude idx_items_name_description" ;;
	F2S0) want="idx_items_status_bumped_at_id" ;;
	S1) want="idx_items_status_bumped_at_id idx_items_status_latitude_longitude" ;;
	F0) want="" ;;
	F1) want="idx_items_status" ;;
	*) echo "모르는 state: $1" >&2; return 1 ;;
	esac
	local have
	have=$(sql -e "SELECT DISTINCT index_name FROM information_schema.statistics WHERE table_schema='rental_load' AND table_name='items'")
	for idx in "${!DEF[@]}"; do
		local in_want=0 in_have=0
		[[ " $want " == *" $idx "* ]] && in_want=1
		grep -qx "$idx" <<<"$have" && in_have=1
		if ((in_have && !in_want)); then echo "DROP $idx"; sql -e "ALTER TABLE items DROP INDEX $idx"; fi
	done
	for idx in $want; do
		if ! grep -qx "$idx" <<<"$have"; then echo "${DEF[$idx]}"; sql -e "ALTER TABLE items ${DEF[$idx]}"; fi
	done
	sql -e "ANALYZE TABLE items" >/dev/null
}

# bench 출력의 '#' 줄에 data·bp·state·phase를 붙여 원본 파일에 쌓는다
record() { # $1 data $2 bp $3 state $4 phase, stdin = mysql 출력
	grep '^#' | awk -v p="$1\t$2\t$3\t$4" -F'\t' '{print p "\t" $0}' >>"$OUT/raw.tsv"
}

run_bench() { # $1 mode $2 labels $3 warmup $4 runs [$5 explain]
	node "$BENCH" "$1" "$2" "$3" "$4" "${5:-}" >"$TMP/bench.sql"
	sql <"$TMP/bench.sql"
}

case "${1:-}" in
shrink30k)
	sql -e "DELETE FROM item_images WHERE item_id > 30000; DELETE FROM item_available_periods WHERE item_id > 30000; DELETE FROM items WHERE id > 30000; OPTIMIZE TABLE item_images; OPTIMIZE TABLE item_available_periods; OPTIMIZE TABLE items;"
	exit 0
	;;
set)
	set_state "${2:?state}"
	exit 0
	;;
clean-rentals)
	sql -e "DELETE FROM rentals WHERE id > 100000"
	exit 0
	;;
reset)
	sql -e "RESET PERSIST IF EXISTS innodb_buffer_pool_dump_at_shutdown; RESET PERSIST IF EXISTS innodb_buffer_pool_size;"
	"${DC[@]}" restart mysql >/dev/null 2>&1
	wait_mysql
	exit 0
	;;
esac

DATA=${1:?data(30k|300k)}
STATE=${2:?state}
shift 2
BPS=("${@:-128}")

MODE=box
[[ "$STATE" == V22 ]] && MODE=fulltext
FEED=(feed_dense_3km feed_sparse_3km feed_dense_6km feed_dense_page5)
SEARCH=(search_kw_list,search_kw_count search_cat_price_list,search_cat_price_count search_period_list,search_period_count)
case "$STATE" in
V22 | F2S0) UNITS=("${FEED[@]}" "${SEARCH[@]}") ;;
S1) UNITS=("${SEARCH[@]}") ;;
*) UNITS=("${FEED[@]}") ;;
esac

flush=$(sql -e "SELECT @@innodb_flush_method")
echo "innodb_flush_method=$flush" | tee "$OUT/settings.txt"
count=$(sql -e "SELECT COUNT(*) FROM items")
echo "[$(date +%T)] $DATA($count) $STATE 인덱스 맞춤"
set_state "$STATE"

for bp in "${BPS[@]}"; do
	for unit in "${UNITS[@]}"; do
		restart_cold "$bp"
		echo "[$(date +%T)] $DATA ${bp}MB $STATE 콜드 $unit"
		run_bench "$MODE" "$unit" 0 1 | record "$DATA" "$bp" "$STATE" cold
	done
	for unit in "${UNITS[@]}"; do
		for label in ${unit//,/ }; do
			# 예열 3회(마지막 회만 시간을 본다) → 20회 또는 10회
			probe=$(run_bench "$MODE" "$label" 2 1 | tee >(record "$DATA" "$bp" "$STATE" probe) | awk -F'\t' '$1=="#T"{print $4}')
			n=20
			awk -v t="$probe" 'BEGIN{exit !(t > 2000)}' && n=10
			echo "[$(date +%T)] $DATA ${bp}MB $STATE 웜 $label (예열 ${probe}ms → ${n}회)"
			run_bench "$MODE" "$label" 0 "$n" | record "$DATA" "$bp" "$STATE" warm
		done
	done
	labels=$(IFS=,; echo "${UNITS[*]}")
	run_bench "$MODE" "$labels" 0 0 explain | tr -d '\r' >"$OUT/explain-$DATA-$bp-$STATE.txt"
	node scripts/load/query-index/summarize-explain.mjs <"$OUT/explain-$DATA-$bp-$STATE.txt" |
		awk -v p="$DATA\t$bp\t$STATE" '{print p "\t" $0}' >>"$OUT/explain.tsv"
done
echo "[$(date +%T)] $DATA $STATE 끝"
