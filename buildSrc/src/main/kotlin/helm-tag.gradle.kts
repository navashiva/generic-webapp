plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmTag — stamp HEAD with the resolved chart version
//
// Creates an annotated git tag  {version}  (e.g. "0.1.3") so that the next
// invocation of helmPackage increments to the following patch.
//
// Annotated tags (-a) are required when tag.gpgsign=true is set globally.
//
// Typical CI pipeline:
//   ./gradlew helmPublish helmTag -PhelmTagPush=true
//
// Optional arguments:
//   -PhelmTagPush=true   (or HELM_TAG_PUSH=true)  — push the tag to origin
//   Tag push is silently skipped on non-main / non-release/* branches.
// =============================================================================
tasks.register("helmTag") {
    description = "Tag HEAD with the resolved chart version (${helm.version}) and optionally push"
    group       = "helm"
    dependsOn("helmPackage")

    doLast {
        val tag  = helm.version
        val push = prop(project, "helmTagPush", "HELM_TAG_PUSH")?.toBoolean() == true

        fun git(vararg args: String) {
            val exit = ProcessBuilder(*args)
                .directory(rootDir)
                .inheritIO()
                .start()
                .waitFor()
            if (exit != 0) throw GradleException("'${args.joinToString(" ")}' exited with code $exit")
        }

        logger.lifecycle("Tagging HEAD as $tag")
        git("git", "tag", "-a", tag, "-m", "Release $tag")

        if (push) {
            val canPush = helm.branch == "main" || helm.branch.startsWith("release/")
            if (canPush) {
                logger.lifecycle("Pushing tag $tag to origin")
                git("git", "push", "origin", tag)
            } else {
                logger.warn(
                    "w: Tag push skipped — -PhelmTagPush=true is only honoured on 'main' or " +
                    "'release/*' branches (current: '${helm.branch}').\n" +
                    "   Tag $tag was created locally. Push it manually if intentional: " +
                    "git push origin $tag"
                )
            }
        } else {
            logger.lifecycle("Tag $tag created locally — run 'git push origin $tag' to publish it")
        }
    }
}
