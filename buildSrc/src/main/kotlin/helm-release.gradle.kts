import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmRelease — create a GitHub Release and upload chart .tgz + source zip
//
// Creates a GitHub Release tagged at the resolved chart version, then uploads:
//   1. <name>-<version>.tgz         — packaged Helm chart (helm install-ready)
//   2. <name>-<version>-source.zip  — chart source tree   (auditable / readable)
//
// If the tag does not yet exist on the remote, GitHub creates it automatically
// at target_commitish (the current branch). If the tag already exists it is
// reused as-is; no conflict arises.
//
// Only permitted on 'main' or 'release/*' branches. Snapshot builds are
// silently skipped with a warning to prevent accidental releases.
//
// Required arguments (-P flag or env var):
//   -PgithubToken=<token>       GITHUB_TOKEN       — PAT or Actions token (contents: write)
//   -PgithubRepo=<owner/repo>   GITHUB_REPOSITORY  — e.g. acme/my-webapp
//
// Optional arguments:
//   -PgithubReleaseBody=<text>  — Markdown release description (default: empty)
//   -PgithubPrerelease=true     — Mark as pre-release         (default: false)
// =============================================================================
tasks.register("helmRelease") {
    description = "Publish a GitHub Release with chart .tgz + source zip  (${helm.packageName})"
    group       = "helm"
    dependsOn("helmPackage", "helmSourceArchive")
    // When helmTag is also in the build, ensure the annotated tag is pushed first so
    // the GitHub Release API reuses it rather than auto-creating a lightweight tag.
    mustRunAfter("helmTag")

    doLast {
        // ── Branch guard ───────────────────────────────────────────────────────
        if (helm.branch != "main" && !helm.branch.startsWith("release/")) {
            logger.warn(
                "w: GitHub Release skipped — helmRelease is only honoured on 'main' or " +
                "'release/*' branches (current: '${helm.branch}').\n" +
                "   Snapshot builds must not be published as official GitHub Releases."
            )
            return@doLast
        }

        // ── Configuration ──────────────────────────────────────────────────────
        val token      = requiredProp(project, "githubToken",      "GITHUB_TOKEN")
        val repoSlug   = requiredProp(project, "githubRepo",       "GITHUB_REPOSITORY")   // owner/repo
        val noteBody   = prop(project, "githubReleaseBody")        ?: ""
        val prerelease = prop(project, "githubPrerelease")?.toBoolean() ?: false

        val chartTgz  = helm.outputDir.get().file(helm.packageName).asFile
        val sourceZip = helm.outputDir.get().file(helm.sourceArchiveName).asFile

        // ── Helpers ────────────────────────────────────────────────────────────
        /** Escape a raw string for embedding inside a JSON string literal. */
        fun escJson(s: String) = s
            .replace("\\", "\\\\")
            .replace("\"",  "\\\"")
            .replace("\n",  "\\n")
            .replace("\r",  "\\r")
            .replace("\t",  "\\t")

        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

        fun githubPost(url: String, contentType: String, body: HttpRequest.BodyPublisher): HttpResponse<String> =
            client.send(
                HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Authorization",        "Bearer $token")
                    .header("Accept",               "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .header("Content-Type",         contentType)
                    .POST(body)
                    .build(),
                HttpResponse.BodyHandlers.ofString()
            )

        // ── 1. Create the GitHub Release ───────────────────────────────────────
        val releaseJson = buildString {
            append("""{"tag_name":"${escJson(helm.version)}"""")
            append(""","target_commitish":"${escJson(helm.branch)}"""")
            append(""","name":"${escJson("${helm.chartName} ${helm.version}")}"""")
            append(""","body":"${escJson(noteBody)}"""")
            append(""","draft":false""")
            append(""","prerelease":$prerelease}""")
        }

        logger.lifecycle("Creating GitHub Release : $repoSlug  tag=${helm.version}")

        val createResp = githubPost(
            "https://api.github.com/repos/$repoSlug/releases",
            "application/json",
            HttpRequest.BodyPublishers.ofString(releaseJson)
        )

        when (val status = createResp.statusCode()) {
            in 200..299 -> logger.lifecycle("Release created         : HTTP $status")
            401 -> throw GradleException(
                "HTTP 401 — verify that GITHUB_TOKEN (or -PgithubToken) is valid and not expired."
            )
            403 -> throw GradleException(
                "HTTP 403 — token lacks 'contents: write' permission on '$repoSlug'."
            )
            422 -> throw GradleException(
                "HTTP 422 — a release for tag '${helm.version}' already exists on '$repoSlug'.\n" +
                "  Delete the existing release/tag before re-publishing, or advance the version."
            )
            else -> throw GradleException(
                "Failed to create GitHub Release: HTTP $status\n${createResp.body()}"
            )
        }

        // ── 2. Parse the asset upload URL from the API response ────────────────
        // Response contains: "upload_url": "https://uploads.github.com/.../assets{?name,label}"
        // Strip the RFC 6570 template suffix  {?name,label}  before use.
        val uploadUrl = Regex(""""upload_url"\s*:\s*"([^"]+)"""")
            .find(createResp.body())
            ?.groupValues?.get(1)
            ?.substringBefore("{")
            ?: throw GradleException(
                "Could not parse upload_url from GitHub API response:\n${createResp.body()}"
            )

        val releaseHtmlUrl = Regex(""""html_url"\s*:\s*"([^"]+)"""")
            .find(createResp.body())
            ?.groupValues?.get(1)
            ?: "(url unavailable)"

        // ── 3. Upload assets ───────────────────────────────────────────────────
        fun upload(file: File, mediaType: String) {
            logger.lifecycle("Uploading               : ${file.name}  (${file.length() / 1024} KB)")
            val resp = githubPost(
                "$uploadUrl?name=${file.name}", mediaType,
                HttpRequest.BodyPublishers.ofFile(file.toPath())
            )
            when (val s = resp.statusCode()) {
                in 200..299 -> logger.lifecycle("Uploaded                : ${file.name}")
                else        -> throw GradleException(
                    "Asset upload failed for '${file.name}': HTTP $s\n${resp.body()}"
                )
            }
        }

        upload(chartTgz,  "application/gzip")
        upload(sourceZip, "application/zip")

        logger.lifecycle("Release published       : $releaseHtmlUrl")
    }
}
