// 단건 조회 측정(chore/query-index-single)용 SQL을 만든다. 쿼리는 gen-queries.mjs의 대표 쿼리 그대로다.
// 쿼리마다 바로 뒤에서 performance_schema.events_statements_history의 직전 문장(=그 쿼리) 시간·읽은 행 수와,
// 앞뒤 Innodb_pages_read(디스크에서 읽은 페이지 수, 미리 읽기 포함)를 '#' 줄로 찍는다. summarize-single.mjs가 이 줄만 읽는다.
// 사용: node scripts/load/query-index/bench-queries.mjs <mode> <labels> <warmup> <runs> [explain]
//   mode: box | fulltext (gen-queries.mjs와 같다). labels: 쉼표로 구분한 쿼리 이름(예 search_kw_list,search_kw_count)
//   warmup: 재지 않고 먼저 실행할 횟수(콜드는 0). runs: 잴 횟수. explain을 붙이면 끝에 EXPLAIN ANALYZE 1회
//   동네는 query-index.md와 같다(밀집 regions.id 8, 드문 359). 날짜는 시드 날짜 2026-11-26.
import { buildQueries } from './gen-queries.mjs';

const [mode = 'box', labels = '', warmup = '0', runs = '1', explain = ''] = process.argv.slice(2);
const all = buildQueries(mode, 37.580096806849, 126.984784487479, 37.44936579281, 127.058247079805);
const want = labels.split(',').filter(Boolean);
const picked = want.map((l) => {
	const found = all.find((q) => q.label === l);
	if (!found) throw new Error(`모르는 쿼리: ${l}`);
	return found;
});

const reads = (tag, label, i) =>
	`SELECT '${tag}', '${label}', ${i}, variable_value FROM performance_schema.global_status WHERE variable_name='Innodb_pages_read';`;
const timing = (label, i) =>
	`SELECT '#T', '${label}', ${i}, ROUND(TIMER_WAIT/1e9, 3), ROWS_EXAMINED, ROWS_SENT FROM performance_schema.events_statements_history WHERE THREAD_ID=PS_CURRENT_THREAD_ID() ORDER BY EVENT_ID DESC LIMIT 1;`;

const out = [];
for (const { label, sql } of picked) {
	for (let w = 0; w < Number(warmup); w++) out.push(`${sql};`);
	for (let i = 1; i <= Number(runs); i++) {
		out.push(reads('#R0', label, i), `${sql};`, timing(label, i), reads('#R1', label, i));
	}
}
if (explain) {
	for (const { label, sql } of picked) out.push(`SELECT '${label}' AS q;`, `EXPLAIN ANALYZE ${sql};`);
}
console.log(out.join('\n'));
