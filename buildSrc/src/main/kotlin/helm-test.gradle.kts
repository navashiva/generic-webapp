plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmTest — render all templates to verify YAML output (no cluster needed)
//
// Runs `helm template --debug` against the chart, which exercises every
// template file and Sprig function call. Fails fast on any rendering error.
// Pass -PhelmTestValuesFile=<path> to overlay CI-specific values.
// =============================================================================
tasks.register<Exec>("helmTest") {
    description = "Render chart templates and validate YAML output (helm template --debug)"
    group       = "helm"
    dependsOn("helmLint")

    inputs.dir(helm.chartDir)
    prop(project, "helmTestValuesFile")?.also { inputs.file(it) }

    commandLine(buildList<String> {
        add("helm")
        add("template")
        add("--debug")
        add("ci-release")           // synthetic release name for template rendering
        add(helm.chartDir)
        prop(project, "helmTestValuesFile")?.let {
            add("--values")
            add(it)
        }
    })

    // `helm template --debug` emits hundreds of lines of rendered YAML —
    // suppress stdout to keep CI logs readable; rendering errors still surface on stderr.
    standardOutput = java.io.OutputStream.nullOutputStream()
}

// =============================================================================
// helmUnitTest — run helm-unittest test suites
//
// Requires the helm-unittest plugin installed once per machine:
//   helm plugin install --verify=false \
//       https://github.com/helm-unittest/helm-unittest
//
// Test files live in src/test (not inside the chart) to mirror Java conventions:
//   src/test/helm/webapp/tests/*_test.yaml
//
// The --file flag accepts paths relative to the chart directory, so we compute
// the relative path from helmChartDir to helmTestDir at configuration time.
// =============================================================================
tasks.register<Exec>("helmUnitTest") {
    description = "Run Helm chart unit tests (helm unittest)"
    group       = "helm"
    dependsOn("helmLint")

    inputs.dir(helm.chartDir)
    inputs.dir(helm.testDir)

    // Compute the path to test files relative to the chart directory.
    // helm-unittest's --file flag resolves patterns relative to the chart root,
    // so we relativize: src/main/helm/webapp → src/test/helm/webapp/tests = ../../../test/helm/webapp/tests
    val relTestGlob = project.file(helm.chartDir).toPath()
        .relativize(project.file(helm.testDir).toPath())
        .toString() + "/*.yaml"

    commandLine("helm", "unittest", "--file", relTestGlob, helm.chartDir)
}
