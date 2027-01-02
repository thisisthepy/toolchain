[English](https://github.com/thisisthepy/toolchain/blob/develop/README.md) | 한국어

<div align="center">

# toolchain

**Kotlin Multiplatform 앱의 Python 절반을 Gradle 에 선언하고, 그대로 배포하세요.**

[![License: Apache-2.0](https://img.shields.io/badge/license-Apache--2.0-0f9d76.svg)](https://github.com/thisisthepy/toolchain/blob/develop/LICENSE)
![Kotlin](https://img.shields.io/badge/Kotlin-2.1-7f52ff.svg?logo=kotlin&logoColor=white)
![Gradle](https://img.shields.io/badge/Gradle-9.5-02303a.svg?logo=gradle&logoColor=white)
![Targets](https://img.shields.io/badge/targets-Android%20%7C%20iOS%20%7C%20Desktop-0f9d76.svg)

[가이드](https://thisisthepy.github.io/toolchain/index.html) · [시작하기](https://thisisthepy.github.io/toolchain/getting-started.html) · [상태](https://thisisthepy.github.io/toolchain/status.html) · [생태계](https://thisisthepy.github.io/toolchain/ecosystem.html)

</div>

---

## 💡 왜 필요한가

Python 을 내장한 Kotlin Multiplatform 앱에는 맞물려 돌아가야 하는 빌드가 둘 있습니다. Gradle 이
이미 아는 Kotlin 빌드, 그리고 Gradle 이 모르는 Python 빌드(인터프리터 버전, 패키지, 플랫폼별
번들, 에셋)입니다. `toolchain` 은 그 간극을 메우는 Gradle 플러그인입니다. `kotlin { }` 블록 옆에
`python { }` 블록 하나를 쓰면, 빌드가 Python 의존성을 설치하고, 타깃마다 코드를 번들링하고, 각
플랫폼의 패키징 단계가 가져갈 자리에 페이로드를 놓습니다.

방식은 **재구현이 아니라 위임**입니다. 의존성 해석과 번들링은
[`pypackpack`](https://github.com/thisisthepy/pypackpack) (내부적으로 `uv`) 이 하고, 페이로드 실행은
[`python-multiplatform`](https://github.com/thisisthepy/python-multiplatform) 이 맡습니다.
`toolchain` 은 그 사이의 Gradle 어휘를 맡습니다.

## ✨ 기능

- 🧩 **DSL 블록 하나**: `compileSdk`, 플랫폼, `buildTypes`, `sourceSets`, `packaging` 을 모두
  `python { }` 안에.
- 📦 **실제 의존성 설치**: `implementation("pkg")` 와 `integration("pkg")` 가 `pypackpack` 을 거쳐
  실제 `uv add` 가 됩니다.
- 🚀 **변형마다 태스크 하나**: 플랫폼 변형 × 빌드 타입마다
  `buildPython<Variant><BuildType>` / `packagePython<Variant><BuildType>` 가 생기고, 지원되지 않는
  변형은 그것만 실패합니다.
- 🔌 **산출물에 실제로 들어감**: 번들이 데스크톱 jar 의 리소스와 APK 의 `assets/` 로 스테이징됩니다.
- 🧪 **조용히 넘어가지 않음**: 알 수 없는 버전 문자열, 매핑되지 않는 플랫폼, 지원되지 않는 컴파일
  레벨은 컴파일만 되고 아무 일도 안 하는 대신, 이유를 밝히며 거부됩니다.
- 🐍 **Python 사용자를 위한 `tcl`**: Gradle 프로젝트 없이 `tcl install <package>`.

## 🚀 빠른 시작

`toolchain` 과 `pypackpack` 은 2027년 1월 1일부터 플러그인 마커까지 Maven Central 에 있습니다. `pluginManagement.repositories` 에
`mavenCentral()` 을 두고, `PATH` 에 [`uv`](https://docs.astral.sh/uv/) 가 있으면 됩니다. `google()` 은 Android 에만 필요합니다.

```kotlin
// settings.gradle.kts
pluginManagement { repositories { mavenCentral(); google() } }
dependencyResolutionManagement { repositories { mavenCentral(); google() } }
```

| 좌표 | 무엇 |
|---|---|
| 플러그인 id `org.thisisthepy.python.multiplatform` | Gradle 플러그인; Maven Central 의 마커로 해석 |
| `org.thisisthepy.python.multiplatform:toolchain` | 플러그인 구현 아티팩트 |
| PyPI `toolchain-lite` | Python 사용자를 위한 명령줄 도구 `tcl` (`uv tool install toolchain-lite`) |

Kotlin Multiplatform 옆에 플러그인을 적용하고 `pypackpack` 패키지를 가리키게 합니다. 아래는
`usage-example/build.gradle.kts` 를 줄인 것입니다.

```kotlin
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)  // AGP 9
    id("org.thisisthepy.python.multiplatform") version "1.0.1"
}

python {
    compileSdk = PY3_15_0                       // python-multiplatform 이 제공하는 CPython (3.15.0t)
    localLibraryPath = "src/commonMain/python"  // pypackpack 패키지: pyproject.toml + src/main/<pkg>
    packaging {
        fileName = "usage-example"
    }
}
```

```shell
./gradlew -p usage-example packagePython             # 설치 → 번들 → zip (usage-example/ 은 별도 빌드)
./gradlew -p usage-example stagePythonBundle         # android, ios, desktop 용 python/ 스테이징
```

> **Python 코드의 타입을 검사합니다.** 번들에 담기 전에 직접 쓴 모듈에 `typedpythonCheck` 를 돌리고, 타입 표기가 없는 함수가 있으면
> 빌드가 멈춥니다. `def hi(name: str) -> str:` 처럼 쓰세요. 설치한 패키지는 검사하지 않습니다.

> **iOS, 임시:** usage-example 의 Xcode 단계(`usage-example/src/iosMain/install-python-phase.sh`)는
> python-multiplatform#90 이 published 플러그인으로 그 배선을 제공할 때까지 `Python.xcframework` 와 stdlib 을 위해
> python-multiplatform 체크아웃을 가리키는 `PYTHON_MULTIPLATFORM_DIR` 가 필요합니다.

> **AGP 9의 Android:** AGP 9는 Kotlin Multiplatform 플러그인과 `com.android.application`을 한 모듈에 함께
> 적용하지 않습니다. 공유 모듈은 `com.android.kotlin.multiplatform.library`를 적용하고, 애플리케이션은 별도
> 모듈(`usage-example/androidApp`)이 됩니다. 이 플러그인은 공유 모듈에만 적용합니다. Python 페이로드는 그
> 라이브러리의 에셋이 되어 APK에 들어갑니다. 애플리케이션 모듈에는 한 줄이 필요합니다. 플러그인이 다른
> 모듈에서 대신 써 줄 수 없고, 빠져 있으면 경고합니다.
>
> ```kotlin
> android {
>     androidResources { ignoreAssetsPattern = "!.svn:!.git:!.ds_store:!*.scc:.*:!CVS:!thumbs.db:!picasa.ini:!*~" }
> }
> ```
>
> AGP 기본값에서 `<dir>_*`만 뺀 값입니다. 기본값은 `_`로 시작하는 Python 패키지 디렉터리(numpy의
> `_core`)를 모두 떨어뜨립니다. 이 구조에서 dev agent의 `INTERNET` 권한은 활성 Python 빌드 타입을
> 따릅니다. release APK는 `-Ppython.buildType=release`로 빌드하세요.

타깃마다 번들을 따로 만들고 싶다면 플랫폼과 빌드 타입을 선언합니다.

```kotlin
python {
    android("android") { androidSdk = 24 }
    listOf(androidArm64(), androidX64())
    desktop()
    listOf(macosArm64(), linuxX64())
    buildTypes {
        getByName("debug") { compileLevel = "instant" }
    }
}
// → buildPythonAndroidArm64Debug, packagePythonMacosArm64Debug, …
```

Python 만 쓰나요? Gradle 빌드 없이:

```shell
uv tool install toolchain-lite
tcl install pythonx-compose
```

## 🧭 한눈에 보는 구조

```mermaid
flowchart LR
    A["build.gradle.kts<br/>python { }"] --> B["toolchain<br/>Gradle 플러그인"]
    T["tcl install"] --> P
    B -- "uv add" --> P["pypackpack<br/>BackendType.UV"]
    B -- "bundle" --> R["pypackpack<br/>BundleType.RESOURCE"]
    R --> S["build/pythonStaging/<br/>android · ios · desktop"]
    S --> J["데스크톱 jar"]
    S --> K["APK assets/"]
    S -. "Xcode 단계 (수동)" .-> I["iOS 앱"]
    J & K & I --> M["python-multiplatform<br/>런타임"]
```

## 📊 현재 상태

솔직한 요약입니다. 항목별 전체 계약은 가이드의 [상태 페이지](https://thisisthepy.github.io/toolchain/status.html)에 있습니다.

| 영역 | 상태 |
|---|---|
| `compileSdk` 파싱 (alpha / rc / normal) | ✅ 구현 |
| 플랫폼 → 타깃 트리플, Kotlin 타깃 대조, 최소 SDK | ✅ 구현 |
| `debug` / `release` 와 변형별 태스크 그래프 | ✅ 구현 |
| `uv` 를 통한 `implementation` / `integration` 의존성, 소스셋별로 변형마다 그 트리플용으로 설치해 번들에 포함 | ✅ 구현 |
| `instant` 레벨의 `pypackpack` 번들링 | ✅ 구현 |
| `bytecode` 컴파일 레벨 (`.pyc`, `compileSdk` 와 맞는 `.venv` 필요) | ✅ 구현 |
| `native` / `mixed` 컴파일 레벨 | ⏳ 계획: 현재는 명시적으로 거부 |
| 데스크톱 jar 와 APK 로의 스테이징 | 🟡 부분: iOS 는 스테이징만 되고 연결되지 않음 |
| 핫 리로드 | ⏳ 계획: 아직 어느 플랫폼에서도 동작하지 않음 (#103). 실행 중인 앱으로의 라이브 연결이 대신함 |
| 코드 푸시 | 🟡 부분: 검증만, 업로드 없음 |
| `buildFeatures { metaclass, compose }` | ✅ 구현: compose 위치는 Gradle 속성 두 개로 지정 |
| `embedLevel`, `projectFlavors`, `pip { }` | ⏳ 계획 |
| `tcl install` | ✅ 구현 |

## 📖 문서

- **[가이드](https://thisisthepy.github.io/toolchain/index.html)**: 개념, 작업별 가이드, 상태. 영어와 한국어.
- **[English README](https://github.com/thisisthepy/toolchain/blob/develop/README.md)**

## 🤝 기여

이 저장소의 작업은 의도 → 스펙 → 테스트 → 코드 순서로 진행합니다. 동작을 바꾸려면 스펙부터
바꾸고, 그 테스트를 먼저 작성해 실패하는 것을 확인한 뒤 구현합니다. 테스트 실행 방법은 가이드의
[기여 안내](https://thisisthepy.github.io/toolchain/status.html#contributing)에 있습니다.

## 📄 라이선스

[Apache-2.0](https://github.com/thisisthepy/toolchain/blob/develop/LICENSE) © 2024 thisisthepy
