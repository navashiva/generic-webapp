plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmPublishLocal — copy the packaged chart into a local file-based Helm repo
//                    and regenerate its index
//
// Maintains a  file://  Helm repository on the local machine so charts can be
// installed via  helm install  without any remote registry.
//
// What this task does:
//   1. Creates helmLocalRepoDir if it does not exist
//   2. Copies  build/helm/<name>-<version>.tgz  into the repo directory
//   3. Runs    helm repo index <dir>  to regenerate (or create) index.yaml
//   4. If helmLocalRepoName is set, runs  helm repo update <name>  so Helm's
//      cache reflects the new chart immediately
//
// One-time setup (run once per machine to register the repo with Helm):
//   helm repo add <name> file://<helmLocalRepoDir>
//   helm repo update
//
// Configurable via gradle.properties or -P flags:
//   helmLocalRepoDir   — target directory   (default: ~/.helm/repository/local)
//   helmLocalRepoName  — registered repo name for cache refresh (default: unset)
// =============================================================================
tasks.register("helmPublishLocal") {
    description = "Copy ${helm.packageName} to the local Helm repo and regenerate its index"
    group       = "helm"
    dependsOn("helmPackage")

    doLast {
        val repoDir = project.file(
            prop(project, "helmLocalRepoDir")
                ?: "${System.getProperty("user.home")}/.helm/repository/local"
        )
        repoDir.mkdirs()

        // ── Copy the packaged chart ────────────────────────────────────────────
        val src = helm.outputDir.get().file(helm.packageName).asFile
        src.copyTo(repoDir.resolve(helm.packageName), overwrite = true)
        logger.lifecycle("Copied                  : ${helm.packageName}  →  ${repoDir.absolutePath}")

        // ── Regenerate index.yaml ──────────────────────────────────────────────
        // helm repo index scans every .tgz in the directory and writes index.yaml.
        val indexExit = ProcessBuilder("helm", "repo", "index", repoDir.absolutePath)
            .directory(rootDir)
            .inheritIO()
            .start()
            .waitFor()
        if (indexExit != 0) throw GradleException("'helm repo index' exited with code $indexExit")
        logger.lifecycle("Index updated           : ${repoDir.resolve("index.yaml")}")

        // ── Refresh Helm cache (optional) ──────────────────────────────────────
        val repoName = prop(project, "helmLocalRepoName")
        if (repoName != null) {
            val updateExit = ProcessBuilder("helm", "repo", "update", repoName)
                .directory(rootDir)
                .inheritIO()
                .start()
                .waitFor()
            if (updateExit != 0) logger.warn(
                "w: 'helm repo update $repoName' failed — repo may not be registered yet.\n" +
                "   Register it once with:\n" +
                "   helm repo add $repoName file://${repoDir.absolutePath}"
            )
        } else {
            logger.lifecycle(
                "Tip: register this repo once with:\n" +
                "     helm repo add local-helm file://${repoDir.absolutePath}\n" +
                "     helm repo update\n" +
                "   Then set helmLocalRepoName=local-helm in gradle.properties to skip this tip."
            )
        }
    }
}
