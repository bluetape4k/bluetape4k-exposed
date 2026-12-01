# #951 Detekt aggregate의 configuration-cache 호환성

## 배경과 결정

root `detekt`와 `exampleDetekt`의 `doLast` 구현이 `subprojects`, `Project`,
`rootProject`를 task action 안에서 참조해 strict configuration-cache 저장을
실패시켰다. Gradle 9.8.2와 Detekt `2.0.0-alpha.5`에서 `detekt`는
`DefaultProject` 직렬화 오류 1건, `exampleDetekt`는 script object와
`DefaultProject` 직렬화 오류 2건을 재현했다.

aggregate 검증을 `buildSrc`의 `VerifyDetektReportsTask`와
`VerifyExampleDetektTask`로 옮겼다. 각 task는 report directory, source file,
project path, root path를 typed property/file collection으로 입력받고, action은
`File`과 일반 값만 읽는다. root aggregate는 finalizer로 report 검증을 실행하고,
example aggregate도 동일한 finalizer 경계를 유지해 기존 명령과 출력 계약을
보존한다.

## 검증과 리뷰

- TDD RED에서 `./gradlew detekt --configuration-cache --configuration-cache-problems=fail`
  이 `DefaultProject` 직렬화 오류로 실패하는 것을 격리된 작업 트리에서 확인했다.
- `DetektConfigurationCacheTest`는 `detekt`와 `exampleDetekt` 각각에 대해 strict
  configuration-cache 저장, 동일 인자 재사용, 실제 aggregate task 실행을
  확인한다. 두 번째 실행은 `UP-TO-DATE`로 검증을 건너뛰지 않도록 검사한다.
- `./gradlew :buildSrc:test --tests DetektConfigurationCacheTest --no-configuration-cache`
  가 통과했다.
- `./gradlew detekt --configuration-cache --configuration-cache-problems=fail`
  은 `BUILD SUCCESSFUL`, `Configuration cache entry stored`와
  `:verifyDetektReports` 실행을 확인했다. 동일 명령 재실행은
  `Configuration cache entry reused`와 `:verifyDetektReports` 실행을 확인했다.
- `./gradlew exampleDetekt --configuration-cache --configuration-cache-problems=fail`
  은 `BUILD SUCCESSFUL`, `Configuration cache entry stored`와
  `:verifyExampleDetekt` 실행을 확인했다. 동일 명령 재실행도
  `Configuration cache entry reused`와 기존 `Example pattern rules passed` 출력을
  유지했다.

## 향후 보호 기준

1. aggregate task action에서 Gradle script, `Project`, 또는 script-local
   collection을 캡처하지 않는다. 모든 경로와 값은 typed task property로
   선언하고 configuration 시점에 provider/file collection으로 구성한다.
2. strict configuration-cache 회귀 테스트는 저장·재사용 메시지와 함께 실제
   task action 실행 여부를 확인한다. cache가 녹색이라는 사실만으로 aggregate
   검증이 실행되었다고 간주하지 않는다.
3. report가 없거나 비어 있으면 finalizer가 fail-closed로 중단해야 하며,
   기존 example source 규칙과 로그 계약을 유지한다.
