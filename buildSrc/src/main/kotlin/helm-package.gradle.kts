plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmPackage — produce the versioned .tgz archive
//
// The chart version is NOT read from Chart.yaml (which holds 0.0.0-dev as a
// placeholder). Instead it is resolved by resolveChartVersion() at Gradle
// configuration time and injected via  helm package --version <ver>.
//
// Version resolution order:
//   1. -PchartVersion=x.y.z   explicit pin
//   2. baseVersion + git tags  auto-patch increment
// =============================================================================
tasks.register<Exec>("helmPackage") {
    description = "Package the Helm chart → build/helm/${helm.packageName}"
    group       = "helm"
    dependsOn("helmTest", "helmUnitTest")

    inputs.dir(helm.chartDir)
    outputs.file(helm.outputDir.map { it.file(helm.packageName) })

    doFirst {
        val buildType = when {
            helm.branch == "main"              -> "release"
            helm.branch.startsWith("release/") -> "release (${helm.branch})"
            else                               -> "snapshot (${helm.branch})"
        }
        logger.lifecycle("Branch      : ${helm.branch}  [$buildType]")
        logger.lifecycle("Packaging   : ${helm.chartName}  version=${helm.version}")
        helm.outputDir.get().asFile.mkdirs()
    }

    commandLine(
        "helm", "package", helm.chartDir,
        "--version",     helm.version,          // overrides the 0.0.0-dev placeholder in Chart.yaml
        "--destination", helm.outputDir.get().asFile.absolutePath
    )
}

// =============================================================================
// helmSourceArchive — zip chart source for GitHub Release uploads
//
// Produces build/helm/<name>-<version>-source.zip with all chart files
// rooted at <name>-<version>/ so the archive self-extracts cleanly.
// Does not depend on helmPackage — it only archives the source tree.
// =============================================================================
tasks.register<Zip>("helmSourceArchive") {
    description = "Package Helm chart source → build/helm/${helm.sourceArchiveName}"
    group       = "helm"

    from(helm.chartDir) {
        into("${helm.chartName}-${helm.version}")   // zip root: webapp-0.1.0/
    }

    destinationDirectory.set(helm.outputDir)
    archiveFileName.set(helm.sourceArchiveName)
}
