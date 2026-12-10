# buildSrc assertion 정책

`buildSrc`는 루트 프로젝트와 분리된 Gradle bootstrap build입니다. 따라서
published `bluetape4k-assertions` artifact를 buildSrc에 추가하면 bootstrap 의존성
경계가 바뀌고, 루트 프로젝트의 production/published dependency graph와 다른
해석 경로가 생깁니다.

## 현재 정책

- `buildSrc/src/test/kotlin`의 assertion은 `kotlin.test`의 다음 목록만 허용합니다.
  `Test`, `assertContains`, `assertEquals`, `assertFailsWith`, `assertFalse`,
  `assertNotNull`, `assertTrue`
- JUnit assertion, AssertJ, Kluent, `bluetape4k-assertions`,
  `bluetape4k-junit5` assertion import는 buildSrc에서 허용하지 않습니다.
- `check`와 `error`는 buildSrc 순수 helper의 내부 불변식 검증에 사용할 수 있지만,
  `buildSrc` 밖의 테스트 assertion 정책을 대체하지 않습니다.
- `buildSrc/build.gradle.kts`에는 `bluetape4k-assertions` dependency를 선언하지
  않습니다. `verifyBuildSrcAssertionPolicy`가 이 경계를 source import 기준으로
  fail-closed 검증합니다.

## 해소 조건

다음 중 하나가 충족될 때에만 정책을 재검토합니다.

1. Gradle bootstrap build가 published Bluetape4k test artifact를 별도 leakage 없이
   안정적으로 해석하고 고정할 수 있는 공식 dependency 경로를 갖춘다.
2. buildSrc 테스트를 외부 fixture로 분리하여 루트 assertion dependency를 안전하게
   주입할 수 있는 구조가 마련된다.

그 전까지는 새 assertion import를 추가할 때 허용 목록, 이 문서, guard 테스트를
같이 갱신하고 `./gradlew -p buildSrc verifyBuildSrcAssertionPolicy`를 실행합니다.
