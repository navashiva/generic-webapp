plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmLint — validate chart syntax and structure
// =============================================================================
tasks.register<Exec>("helmLint") {
    description = "Validate Helm chart syntax and structure (helm lint)"
    group       = "helm"

    inputs.dir(helm.chartDir)

    commandLine(buildList<String> {
        add("helm")
        add("lint")
        if (prop(project, "helmLintStrict")?.toBoolean() == true) add("--strict")
        add(helm.chartDir)
    })
}
