// Provides the `base` lifecycle plugin (clean, assemble, check, build) and
// registers the HelmContext extension under the name "helm".
//
// Every other helm-*.gradle.kts plugin declares `id("helm-base")` in its
// plugins block. Gradle applies a plugin at most once per project, so this
// script is safe to include in multiple convention plugins.

plugins {
    base   // clean, assemble, check, build lifecycle tasks
}

extensions.create("helm", HelmContext::class.java, project)

val helm = the<HelmContext>()

// Expose the resolved chart version as the Gradle project version so that
// artefact coordinates (group:name:version) always reflect the Helm version.
group   = "com.example"
version = helm.version
