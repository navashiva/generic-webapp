// =============================================================================
// Helm Chart — Gradle Build
// =============================================================================
//
// Task graph:
//
//   helmLint ──► helmTest ──────────────────► helmPackage ──┬──► helmPublish ──► helmTag
//       │             │                            ▲        ├──► helmRelease ◄── helmSourceArchive
//       │         helmUnitTest ───────────────────►│        └──► helmPublishLocal
//       │             │
//       └─────────────┴──► check (Gradle lifecycle)
//                         helmPackage ──► assemble (Gradle lifecycle)
//
// Project layout (mirrors standard Java src/main + src/test convention):
//
//   src/main/helm/webapp/        ← chart source        (helmChartDir)
//   src/test/helm/webapp/tests/  ← unit-test suites    (helmTestDir)
//   build/helm/                  ← packaged .tgz output
//
// Build logic lives in buildSrc/src/main/kotlin/:
//   HelmHelpers.kt                — prop, requiredProp, gitOutput, scanTags,
//                                   chartField, validateReleaseBranch, resolveChartVersion
//   HelmContext.kt                — project extension with resolved chart metadata
//   helm-base.gradle.kts          — extension registration + base plugin
//   helm-lint.gradle.kts          — helmLint
//   helm-test.gradle.kts          — helmTest, helmUnitTest
//   helm-package.gradle.kts       — helmPackage, helmSourceArchive
//   helm-publish.gradle.kts       — helmPublish  (Artifactory)
//   helm-publish-local.gradle.kts — helmPublishLocal  (local file repo)
//   helm-release.gradle.kts       — helmRelease  (GitHub Releases)
//   helm-tag.gradle.kts           — helmTag
//
// Versioning (SemVer — component count controls what gets bumped, branch controls qualifier):
//
//   baseVersion=1       → bumps MINOR: 1.0.0, 1.1.0, 1.2.0 …
//   baseVersion=0.2     → bumps PATCH: 0.2.0, 0.2.1, 0.2.2 …
//   baseVersion=0.1.0   → bumps PATCH (floor): 0.1.0, 0.1.1 …
//   -PchartVersion=x.y.z → hard pin, skips git lookup
//
//   main / release/X.Y  → clean version  (e.g. 1.2.3)
//   any other branch    → snapshot        (e.g. 1.2.3-a1b2c3d)
//   release/1.2         → validates baseVersion prefix == 1.2
//
// Quick reference:
//   ./gradlew helmLint
//   ./gradlew helmTest
//   ./gradlew helmUnitTest
//   ./gradlew helmPackage
//   ./gradlew build                                   # lint + tests + package
//   ./gradlew helmPublish helmTag                     # publish + tag HEAD
//   ./gradlew helmPublish helmTag -PhelmTagPush=true  # publish + tag + push
//   ./gradlew helmPublish \
//       -PartifactoryUrl=https://art.example.com \
//       -PartifactoryUsername=deployer \
//       -PartifactoryPassword=secret
//   ./gradlew helmRelease \                           # GitHub Release: .tgz + source zip
//       -PgithubToken=ghp_xxx \
//       -PgithubRepo=owner/repo
//   ./gradlew helmPublishLocal                        # install to local file-based repo
//   ./gradlew helmPublishLocal -PhelmLocalRepoDir=/path/to/repo
//
// All -P flags fall back to environment variables.
// Defaults for non-sensitive settings live in gradle.properties.
// =============================================================================

plugins {
    id("helm-lint")
    id("helm-test")
    id("helm-package")
    id("helm-publish")
    id("helm-publish-github")
    id("helm-publish-local")
    id("helm-release")
    id("helm-tag")
}

// Wire Gradle lifecycle tasks (all helm tasks are registered by this point)
tasks.named("assemble") { dependsOn("helmPackage") }
tasks.named("check")    { dependsOn("helmLint", "helmTest", "helmUnitTest") }
