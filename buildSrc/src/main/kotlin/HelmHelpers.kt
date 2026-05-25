import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.logging.Logger
import java.io.File

// =============================================================================
// Property helpers
// =============================================================================

/**
 * Returns a Gradle project property (-Pname=value), then an environment variable,
 * then null. Blank values are treated as absent.
 */
fun prop(project: Project, propName: String, envVar: String? = null): String? =
    (project.findProperty(propName) as? String)?.takeIf { it.isNotBlank() }
        ?: envVar?.let { System.getenv(it) }?.takeIf { it.isNotBlank() }

/**
 * Like [prop] but throws a [GradleException] with a clear usage message when
 * the value is absent — fail fast rather than producing a confusing error later.
 */
fun requiredProp(project: Project, propName: String, envVar: String): String =
    prop(project, propName, envVar)
        ?: throw GradleException(
            "Required property '$propName' is not set.\n" +
            "  Gradle flag : ./gradlew ... -P$propName=<value>\n" +
            "  Environment : export $envVar=<value>"
        )

// =============================================================================
// Chart metadata
// =============================================================================

/**
 * Extracts a top-level scalar field from Chart.yaml with a simple regex.
 * Avoids an external YAML dependency; sufficient for the flat top-level fields
 * (name, appVersion) we need here.
 */
fun chartField(project: Project, key: String): String {
    val chartDir  = prop(project, "helmChartDir") ?: "src/main/helm/webapp"
    val chartFile = project.file("$chartDir/Chart.yaml")
    return Regex("""^$key:\s*["']?([^"'\n#]+?)["']?\s*$""", RegexOption.MULTILINE)
        .find(chartFile.readText())
        ?.groupValues?.get(1)?.trim()
        ?: throw GradleException("Field '$key' not found in ${chartFile.path}")
}

// =============================================================================
// Git helpers
// =============================================================================

/**
 * Runs a git command and returns stdout as a trimmed string.
 * Returns null when:
 *   - the command exits with a non-zero status (e.g. no commits yet, detached HEAD)
 *   - git is not on PATH
 *   - the output is blank
 * Stderr is deliberately kept separate so error text never leaks into a version string.
 */
fun gitOutput(rootDir: File, vararg args: String): String? = try {
    val proc = ProcessBuilder(*args)
        .directory(rootDir)
        .start()                         // stderr goes to the terminal, not captured
    val out  = proc.inputStream.bufferedReader().readText().trim()
    val exit = proc.waitFor()
    if (exit == 0) out.takeIf { it.isNotBlank() } else null
} catch (e: Exception) {
    null
}

/**
 * Scans all git tags and returns the maximum integer value of the first capture
 * group of [tagRegex] across all matching lines, or null when nothing matches or
 * git is unavailable.
 */
fun scanTags(rootDir: File, tagRegex: Regex, logger: Logger): Int? {
    val raw = gitOutput(rootDir, "git", "tag", "--list") ?: run {
        logger.warn("w: Cannot read git tags — using baseVersion defaults")
        return null
    }
    return raw.lineSequence()
        .mapNotNull { tagRegex.matchEntire(it.trim())?.groupValues?.get(1)?.toIntOrNull() }
        .maxOrNull()
}

// =============================================================================
// Chart version resolution
// =============================================================================

/**
 * Asserts that [baseVersion] is consistent with a release branch.
 *
 * Release branches must follow `release/MAJOR.MINOR` (e.g. `release/1.2`).
 * The MAJOR.MINOR extracted from the branch name must equal the MAJOR.MINOR
 * prefix of baseVersion.  A 1-component baseVersion (e.g. `1`) is too broad
 * to be pinned to a specific MINOR line and is therefore rejected.
 *
 * Valid:
 *   branch=release/1.2, baseVersion=1.2      ✓
 *   branch=release/1.2, baseVersion=1.2.0    ✓
 *   branch=release/1.2, baseVersion=1.2.5    ✓
 *
 * Invalid:
 *   branch=release/1.2, baseVersion=1        ✗  too broad
 *   branch=release/1.2, baseVersion=1.3      ✗  minor mismatch
 *   branch=release/1.2, baseVersion=2.2      ✗  major mismatch
 */
fun validateReleaseBranch(branch: String, base: String, parts: List<Int>) {
    val branchVersion = branch.removePrefix("release/")
    val branchParts   = branchVersion.split(".").map { seg ->
        seg.toIntOrNull() ?: throw GradleException(
            "Release branch '$branch' has non-numeric version component '$seg'.\n" +
            "  Release branches must follow: release/MAJOR.MINOR  (e.g. release/1.2)"
        )
    }
    if (branchParts.size != 2) throw GradleException(
        "Release branch '$branch' must follow release/MAJOR.MINOR (e.g. release/1.2), " +
        "got: '$branchVersion'"
    )
    if (parts.size < 2) throw GradleException(
        "baseVersion='$base' is too broad for release branch '$branch'.\n" +
        "  A 1-component baseVersion cannot target a specific MINOR line.\n" +
        "  Set baseVersion=${branchVersion} or baseVersion=${branchVersion}.0 in gradle.properties"
    )
    val baseMajorMinor = "${parts[0]}.${parts[1]}"
    if (baseMajorMinor != branchVersion) throw GradleException(
        "baseVersion='$base' is misaligned with release branch '$branch'.\n" +
        "  Branch requires MAJOR.MINOR prefix '$branchVersion', but baseVersion has '$baseMajorMinor'.\n" +
        "  Fix: set baseVersion=${branchVersion} or baseVersion=${branchVersion}.0 in gradle.properties"
    )
}

/**
 * Resolves the chart version from baseVersion (gradle.properties) + git tags,
 * with branch-aware qualifiers.
 *
 * Component count controls which SemVer part is auto-incremented:
 *
 *   Components  baseVersion  Bumps   Examples
 *   ─────────── ──────────── ─────── ───────────────────────────────
 *   1           1            MINOR   1.0.0 → 1.1.0 → 1.2.0
 *   2           0.2          PATCH   0.2.0 → 0.2.1 → 0.2.2
 *   3           0.1.0        PATCH   0.1.0 → 0.1.1 → 0.1.2  (floor clamp)
 *
 * Branch rules:
 *   main / release/X.Y → clean version (e.g. 1.2.3)
 *   any other branch   → version + short SHA (e.g. 1.2.3-a1b2c3d)
 */
fun resolveChartVersion(project: Project): String {
    // Hard pin wins — useful for emergency re-releases or CI overrides
    prop(project, "chartVersion")?.let { return it }

    val base = prop(project, "baseVersion")
        ?: throw GradleException(
            "Required property 'baseVersion' is not set.\n" +
            "  Add one of these to gradle.properties:\n" +
            "    baseVersion=1       → bumps MINOR: 1.0.0, 1.1.0, 1.2.0 …\n" +
            "    baseVersion=0.2     → bumps PATCH: 0.2.0, 0.2.1, 0.2.2 …\n" +
            "    baseVersion=0.1.0   → bumps PATCH (with floor): 0.1.0, 0.1.1 …\n" +
            "  Or pin the full version: ./gradlew ... -PchartVersion=0.1.5"
        )

    val parts: List<Int> = base.split(".").map { seg ->
        seg.toIntOrNull() ?: throw GradleException(
            "baseVersion component '$seg' is not a non-negative integer in: '$base'"
        )
    }
    if (parts.isEmpty() || parts.size > 3) throw GradleException(
        "baseVersion must have 1, 2, or 3 numeric components (e.g. 1 / 0.2 / 0.1.0), got: '$base'"
    )

    val branch    = gitOutput(project.rootDir, "git", "rev-parse", "--abbrev-ref", "HEAD") ?: "unknown"
    val isMain    = branch == "main"
    val isRelease = branch.startsWith("release/")
    if (isRelease) validateReleaseBranch(branch, base, parts)

    val cleanVersion = when (parts.size) {
        // baseVersion=MAJOR → bump MINOR, PATCH always 0
        1 -> {
            val major     = parts[0]
            val tagRegex  = Regex("^v?${Regex.escape(major.toString())}\\.(\\d+)\\.\\d+$")
            val nextMinor = (scanTags(project.rootDir, tagRegex, project.logger) ?: -1) + 1
            "$major.$nextMinor.0"
        }
        // baseVersion=MAJOR.MINOR → bump PATCH, start at 0
        2 -> {
            val (major, minor) = parts
            val tagRegex  = Regex("^v?${Regex.escape("$major.$minor")}\\.(\\d+)$")
            val nextPatch = (scanTags(project.rootDir, tagRegex, project.logger) ?: -1) + 1
            "$major.$minor.$nextPatch"
        }
        // baseVersion=MAJOR.MINOR.PATCH → bump PATCH with floor clamp
        else -> {
            val (major, minor, basePatch) = parts
            val tagRegex  = Regex("^v?${Regex.escape("$major.$minor")}\\.(\\d+)$")
            val nextPatch = scanTags(project.rootDir, tagRegex, project.logger)
                ?.let { maxOf(basePatch, it + 1) } ?: basePatch
            "$major.$minor.$nextPatch"
        }
    }

    // Append short SHA for non-release branches (snapshot / feature builds).
    // If the branch cannot be determined (no commits yet, detached HEAD with no ref name)
    // we emit a clean version rather than a misleading "-unknown" suffix.
    if (isMain || isRelease) return cleanVersion
    val sha = gitOutput(project.rootDir, "git", "rev-parse", "--short", "HEAD") ?: return cleanVersion
    return "$cleanVersion-$sha"
}
