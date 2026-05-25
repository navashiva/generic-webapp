import org.gradle.api.Project
import org.gradle.api.file.Directory
import org.gradle.api.provider.Provider

/**
 * Project extension that holds all resolved Helm chart metadata.
 * Computed once at configuration time and shared by every helm-*.gradle.kts plugin.
 *
 * Registered under the name "helm" by helm-base.gradle.kts:
 *   extensions.create("helm", HelmContext::class.java, project)
 *
 * Accessed from any convention plugin via:
 *   val helm = the<HelmContext>()
 */
open class HelmContext(project: Project) {

    // ── Source / output layout ────────────────────────────────────────────────
    /** Chart source directory — honours -PhelmChartDir override. */
    val chartDir: String = prop(project, "helmChartDir") ?: "src/main/helm/webapp"

    /** helm-unittest test suite directory — honours -PhelmTestDir override. */
    val testDir: String  = prop(project, "helmTestDir")  ?: "src/test/helm/webapp/tests"

    /** Packaged .tgz output directory: build/helm/ */
    val outputDir: Provider<Directory> = project.layout.buildDirectory.dir("helm")

    // ── Chart identity (computed once from Chart.yaml + git) ──────────────────
    val chartName: String         = chartField(project, "name")
    val branch: String            = gitOutput(project.rootDir, "git", "rev-parse", "--abbrev-ref", "HEAD") ?: "unknown"
    val version: String           = resolveChartVersion(project)
    val packageName: String       = "$chartName-$version.tgz"
    val sourceArchiveName: String = "$chartName-$version-source.zip"
}
