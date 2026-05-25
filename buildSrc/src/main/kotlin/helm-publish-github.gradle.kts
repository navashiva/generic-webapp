plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmPublishGitHub — push the packaged chart to GitHub Packages OCI registry
//
// Publishes to  oci://ghcr.io/<owner>  so the chart can be installed with:
//   helm install my-app oci://ghcr.io/<owner>/webapp --version <ver>
//
// Authentication uses a fine-grained token with the `packages:write` scope.
// The password is piped via stdin so it never appears in the process argument
// list and won't leak through `ps` or /proc/*/cmdline.
//
// Required arguments (-P flag or env var):
//   -PgithubToken=<token>   GITHUB_TOKEN              — PAT or Actions token (packages:write)
//
// Resolved automatically in GitHub Actions (no flag needed):
//   GITHUB_ACTOR              — username used for  helm registry login
//   GITHUB_REPOSITORY_OWNER   — OCI namespace        (e.g. "acme")
//
// For local / manual runs supply them explicitly:
//   ./gradlew helmPublishGitHub \
//       -PgithubToken=ghp_xxx \
//       -PgithubActor=your-username \
//       -PgithubOwner=your-org-or-user
// =============================================================================
tasks.register("helmPublishGitHub") {
    description = "Push ${helm.packageName} to GitHub Packages OCI registry (ghcr.io)"
    group       = "helm"
    dependsOn("helmPackage")

    doLast {
        // ── Configuration ──────────────────────────────────────────────────────
        val token = requiredProp(project, "githubToken", "GITHUB_TOKEN")
        val actor = prop(project, "githubActor", "GITHUB_ACTOR")
            ?: throw GradleException(
                "Required property 'githubActor' is not set.\n" +
                "  Gradle flag : -PgithubActor=<github-username>\n" +
                "  Environment : export GITHUB_ACTOR=<github-username>\n" +
                "  (Set automatically in GitHub Actions)"
            )
        val owner = prop(project, "githubOwner", "GITHUB_REPOSITORY_OWNER")
            ?: throw GradleException(
                "Required property 'githubOwner' is not set.\n" +
                "  Gradle flag : -PgithubOwner=<org-or-user>\n" +
                "  Environment : export GITHUB_REPOSITORY_OWNER=<org-or-user>\n" +
                "  (Set automatically in GitHub Actions)"
            )

        val chartTgz  = helm.outputDir.get().file(helm.packageName).asFile
        val registry  = "ghcr.io"
        val targetOci = "oci://$registry/$owner"

        // ── Helper — run a process, stdout/stderr inherit to terminal ──────────
        fun run(vararg args: String) {
            val exit = ProcessBuilder(*args)
                .directory(rootDir)
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start()
                .waitFor()
            if (exit != 0) throw GradleException("'${args.joinToString(" ")}' exited with code $exit")
        }

        // ── 1. Login — pipe token via stdin to keep it out of the process list ─
        logger.lifecycle("Logging in              : $registry  (user=$actor)")
        val loginProc = ProcessBuilder(
            "helm", "registry", "login", registry,
            "--username", actor,
            "--password-stdin"
        )
            .directory(rootDir)
            .redirectOutput(ProcessBuilder.Redirect.INHERIT)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()

        loginProc.outputStream.bufferedWriter().use { it.write(token + "\n") }

        val loginExit = loginProc.waitFor()
        if (loginExit != 0) throw GradleException(
            "helm registry login $registry failed (exit $loginExit).\n" +
            "  Verify that GITHUB_TOKEN has the 'packages:write' scope."
        )

        // ── 2. Push chart ──────────────────────────────────────────────────────
        logger.lifecycle("Pushing                 : ${helm.packageName}  →  $targetOci")
        run("helm", "push", chartTgz.absolutePath, targetOci)
        logger.lifecycle("Published               : $targetOci/${helm.chartName}:${helm.version}")

        // ── 3. Logout — good hygiene even on ephemeral CI runners ──────────────
        run("helm", "registry", "logout", registry)
    }
}
