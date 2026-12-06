# #996 buildSrc assertion bootstrap 예외

## 결정

`buildSrc`는 루트 프로젝트와 분리된 Gradle bootstrap build이므로
`bluetape4k-assertions`를 test dependency로 추가하지 않는다. 대신
`buildSrc/src/test/kotlin`에서 허용한 `kotlin.test` assertion 목록만 사용하고,
JUnit assertion·AssertJ·Kluent·Bluetape4k assertion import는 전용 guard가
fail-closed로 거부한다.

정책과 해소 조건은 [buildSrc/ASSERTION_POLICY.md](../../buildSrc/ASSERTION_POLICY.md)에
기록하고 `verifyBuildSrcAssertionPolicy` 및 `BuildSrcAssertionPolicyTest`로
검증한다. 이 예외는 buildSrc에만 적용되며, 다른 모듈의 assertion 정규화 정책을
완화하지 않는다.

## 재발 방지

- bootstrap build가 자기 자신의 `src/main/kotlin` task class를 build script
  classpath에서 바로 사용할 수 있다고 가정하지 않는다. buildSrc 전용 검증 task는
  Gradle이 제공하는 `Test` task와 compiled test output을 연결하거나, 별도 plugin
  classpath를 명시한다.
- import guard는 Kotlin fixture의 triple-quoted 문자열 안에 있는 예제 import를
  실제 import로 오인하지 않아야 한다. source scan은 문자열·주석 경계를 먼저
  처리한 뒤 import를 판정한다.
- 새 raw assertion을 추가할 때는 허용 목록·정책 문서·guard 테스트를 함께 갱신하고
  `./gradlew -p buildSrc verifyBuildSrcAssertionPolicy`를 실행한다.

## 검증

- RED: 정책 함수가 없는 상태에서 `BuildSrcAssertionPolicyTest` compile failure 재현
- GREEN: `verifyBuildSrcAssertionPolicy` 및 targeted policy tests 통과
- 전체: `./gradlew -p buildSrc test --no-build-cache --no-daemon --max-workers=2`
- check: `./gradlew -p buildSrc check --no-build-cache --no-daemon --max-workers=2`
- bootstrap: `./gradlew help --no-build-cache --no-daemon --max-workers=2`
