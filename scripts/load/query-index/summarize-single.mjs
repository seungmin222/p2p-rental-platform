// run-single.sh가 쌓은 원본(scripts/load/results/query-index-single/raw.tsv)을 표로 만든다(마크다운, 표준 출력).
// 사용: node scripts/load/query-index/summarize-single.mjs [raw.tsv]
// 쿼리 표: 콜드 1회(ms, 디스크 읽기 페이지) | 웜 중앙값·최소·p95(20회 중 19번째, 10회면 최대) | 읽은 행(ROWS_EXAMINED)
// 요청 표: 검색 목록+개수 한 쌍의 합(콜드는 같은 재시작에서 연달아 실행한 두 쿼리의 합, 웜은 중앙값의 합)
import { readFileSync } from 'node:fs';

const file = process.argv[2] ?? 'scripts/load/results/query-index-single/raw.tsv';
const runs = new Map(); // key → { data, bp, state, phase, label, i, ms, rows, sent, r0, r1 }
for (const line of readFileSync(file, 'utf8').split(/\r?\n/)) {
	if (!line) continue;
	const [data, bp, state, phase, tag, label, i, a, b, c] = line.split('\t');
	const key = [data, bp, state, phase, label, i].join('|');
	const r = runs.get(key) ?? { data, bp, state, phase, label, i: Number(i) };
	if (tag === '#T') Object.assign(r, { ms: Number(a), rows: Number(b), sent: Number(c) });
	if (tag === '#R0') r.r0 = Number(a);
	if (tag === '#R1') r.r1 = Number(a);
	runs.set(key, r);
}

const groups = new Map();
for (const r of runs.values()) {
	if (r.phase === 'probe' || r.ms === undefined) continue;
	const key = [r.data, r.bp, r.state, r.label].join('|');
	const g = groups.get(key) ?? { data: r.data, bp: r.bp, state: r.state, label: r.label, cold: null, warm: [] };
	if (r.phase === 'cold') g.cold = r;
	else g.warm.push(r);
	groups.set(key, g);
}

const fmt = (v) => (v === undefined || v === null || Number.isNaN(v) ? '—' : v >= 100 ? v.toFixed(0) : v >= 10 ? v.toFixed(1) : v.toFixed(2));
const median = (xs) => {
	const s = [...xs].sort((a, b) => a - b);
	const m = s.length >> 1;
	return s.length % 2 ? s[m] : (s[m - 1] + s[m]) / 2;
};
const stats = (g) => {
	const ms = g.warm.map((r) => r.ms).sort((a, b) => a - b);
	if (!ms.length) return {};
	const hi = ms.length >= 20 ? ms[Math.ceil(ms.length * 0.95) - 1] : ms.at(-1);
	return { n: ms.length, med: median(ms), min: ms[0], hi, reads: median(g.warm.map((r) => r.r1 - r.r0)) };
};

const order = { '30k': 0, '300k': 1 };
const stateOrder = ['F0', 'F1', 'F2S0', 'S1', 'V22'];
const sorted = [...groups.values()].sort(
	(a, b) => order[a.data] - order[b.data] || Number(a.bp) - Number(b.bp) || a.label.localeCompare(b.label) || stateOrder.indexOf(a.state) - stateOrder.indexOf(b.state),
);
const name = (g) => {
	const feed = g.label.startsWith('feed');
	return { F0: 'F0', F1: 'F1', F2S0: feed ? 'F2' : 'S0', S1: 'S1', V22: feed ? 'F3' : 'S2+F3' }[g.state];
};

console.log('| 데이터 | 버퍼 풀 | 쿼리 | 구성 | 콜드 ms (디스크 읽기) | 웜 중앙값 | 최소 | p95/최대 | 회 | 웜 디스크 읽기 | 읽은 행 |');
console.log('| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |');
for (const g of sorted) {
	const s = stats(g);
	const cold = g.cold ? `${fmt(g.cold.ms)} (${g.cold.r1 - g.cold.r0})` : '—';
	console.log(`| ${g.data} | ${g.bp}MB | ${g.label} | ${name(g)} | ${cold} | ${fmt(s.med)} | ${fmt(s.min)} | ${fmt(s.hi)}${s.n < 20 ? '(최대)' : ''} | ${s.n ?? 0} | ${s.reads ?? '—'} | ${g.warm[0]?.rows ?? g.cold?.rows ?? '—'} |`);
}

console.log('\n| 데이터 | 버퍼 풀 | 검색 요청(목록+개수) | 구성 | 콜드 합 ms | 웜 중앙값 합 ms |');
console.log('| --- | --- | --- | --- | --- | --- |');
const pairs = ['search_kw', 'search_cat_price', 'search_period'];
for (const g of sorted) {
	const p = pairs.find((x) => g.label === `${x}_list`);
	if (!p) continue;
	const c = groups.get([g.data, g.bp, g.state, `${p}_count`].join('|'));
	if (!c) continue;
	const coldSum = g.cold && c.cold ? g.cold.ms + c.cold.ms : undefined;
	console.log(`| ${g.data} | ${g.bp}MB | ${p} | ${name(g)} | ${fmt(coldSum)} | ${fmt(stats(g).med + stats(c).med)} |`);
}
