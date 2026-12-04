# R2DBC Caffeine 퇴출 후보 공백을 retry로 숨기지 않는다

## 배경

PR #983의 hosted write-behind 검증에서 `r2dbc-caffeine/H2`가
R2DBC Caffeine의 `concurrent weighted puts preserve maximum size after quiescent maintenance` 회귀 검증을 실패시켰다.
캐시의 `maintainCapacity()`가
`cache.estimatedSize() > config.maximumSize`를 관찰한 뒤
`eviction.coldest(overflow)`가 빈 퇴출 후보 결과를 반환하면
`IllegalStateException`을 던지는 경로였다. 실패 증거는 run #47275726364와
artifact #15814591477에 남아 있다.

## 원인과 결정

Caffeine의 eviction 후보 조회 결과는 내부 maintenance와 겹치는 순간 비어 있을 수
있다. 따라서 `estimatedSize()`와 후보 조회 결과를 같은 시점의 원자적
관찰로 취급하면 안 된다.

R2DBC 경로에는 JDBC 경로의 선행 수정(#980/#981)과 같은 bounded 처리를
적용했다.

1. `eviction.coldest(overflow).keys`를 우선 사용한다.
2. 후보 결과가 비어 있으면 현재 `cache.asMap().keys`에서 `overflow`개만
   보조 후보로 선택한다.
3. 두 관찰이 모두 비어 있으면 `cleanUp()` 후 map이 비었을 때 capacity
   loop를 종료한다.

재시도나 `skip`으로 실패를 약화하지 않았다. retry가 통과해도 빈 후보 결과를
예외로 전파하는 계약 결함은 남기 때문이다.

## 검증

- Issue #984 회귀 조건을 `2,000`회·동시 `64`개 put·`maximumSize=1`로
  강화했다.
- 정확한 실패 경계는 hosted H2 증거로 RED를 고정했다. 로컬 macOS에서는
  강화 조건 20회가 모두 통과했으며, 이 결과는 timing-sensitive failure를
  부정하지 않는다.
- 수정 후 targeted test와 post-fix 20회 stress가 통과했다.
- `EXPOSED_TEST_DB=H2` R2DBC Caffeine 모듈은 `122 passed, 2 skipped`였다.
- `scripts/verification/run_write_behind_matrix.py`는 clean exact head에서
  통과했고 `r2dbc-caffeine/H2`는 `122 executed, 2 skipped, 0 failed`였다.
- `:bluetape4k-exposed-r2dbc-caffeine:detekt`와 `git diff --check`가
  통과했다.

## 놀라움과 재발 방지

기존 `100`회·`8`개 put·`maximumSize=2` 조건은 내부 maintenance와의 경계를
충분히 압박하지 못했다. Caffeine capacity 회귀는 단일 로컬 통과를 성공
증거로 취급하지 말고, 고강도 concurrent 조건과 hosted write-behind matrix를
함께 확인한다.

앞으로 `maintainCapacity()`를 변경할 때는 다음을 확인한다.

- eviction 후보 결과가 비어 있는 경우에도 bounded map-view fallback이 있는가?
- `estimatedSize()`가 stale할 때 빈 map 종료가 있는가?
- retry/skip 없이 exact-head hosted matrix가 같은 계약을 검증하는가?
