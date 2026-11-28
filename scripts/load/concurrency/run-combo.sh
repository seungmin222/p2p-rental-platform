#!/usr/bin/env bash
# Redisson + 2차 방어 조합(chore/concurrency-lock-combo)을 잰다. 저장소 루트에서 Git Bash로 실행, 약 50분.
# 같은 측정 세션의 기준선으로 RC-P1과 기본 경로 RC-R도 다시 잰다. 기본 경로를 마지막에 돌려 끝나면 앱이 기본 전략으로 돌아가 있다.
# 앞 단계(compose 기동·seed.sql·concurrency/schema.sql)는 scripts/load/README.md "락 전략 비교" 참고.
set -euo pipefail
RUN=scripts/load/concurrency/run.sh
ALL=(same same same partial disjoint distinct)

$RUN RC-RO       REDISSON_OPTIMISTIC       READ_COMMITTED "${ALL[@]}"
$RUN RC-RP1      REDISSON_PESSIMISTIC_ITEM READ_COMMITTED "${ALL[@]}"
$RUN RC-P1-RE    PESSIMISTIC_ITEM          READ_COMMITTED "${ALL[@]}"
$RUN RC-R-RE     DEFAULT                   READ_COMMITTED "${ALL[@]}"
