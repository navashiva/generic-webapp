import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64

plugins {
    id("helm-base")
}

val helm = the<HelmContext>()

// =============================================================================
// helmPublish — HTTP PUT to Artifactory Helm repository
//
// Uses the Artifactory REST API:
//   PUT {artifactoryUrl}/artifactory/{artifactoryRepo}/{filename}
//
// Credentials are encoded into the Authorization header and never appear in
// the process argument list, so they won't leak via `ps` or /proc/*/cmdline.
//
// An X-Checksum-Sha1 header is sent so Artifactory can verify integrity
// without computing the checksum itself.
//
// Required arguments (-P flag or env var):
//   -PartifactoryUrl=<https://art.example.com>    ARTIFACTORY_URL
//   -PartifactoryUsername=<user>                  ARTIFACTORY_USERNAME
//   -PartifactoryPassword=<pass-or-api-key>       ARTIFACTORY_PASSWORD
//
// Optional arguments:
//   -PartifactoryRepo=<helm-local>                ARTIFACTORY_REPO
//   (default value lives in gradle.properties)
// =============================================================================
tasks.register("helmPublish") {
    description = "Publish ${helm.packageName} to an Artifactory Helm repository"
    group       = "helm"
    dependsOn("helmPackage")

    doLast {
        // ── Resolve configuration ──────────────────────────────────────────────
        val baseUrl  = requiredProp(project, "artifactoryUrl",      "ARTIFACTORY_URL")
        val repo     = prop(project, "artifactoryRepo",             "ARTIFACTORY_REPO") ?: "helm-local"
        val username = requiredProp(project, "artifactoryUsername", "ARTIFACTORY_USERNAME")
        val password = requiredProp(project, "artifactoryPassword", "ARTIFACTORY_PASSWORD")

        val chartFile = helm.outputDir.get().file(helm.packageName).asFile
        check(chartFile.exists()) {
            "Chart package not found: ${chartFile.absolutePath}\n" +
            "Run './gradlew helmPackage' first."
        }

        val uploadUrl = "${baseUrl.trimEnd('/')}/artifactory/${repo.trim('/')}/${helm.packageName}"
        logger.lifecycle("Publishing  : ${helm.packageName}  (${chartFile.length() / 1024} KB)")
        logger.lifecycle("Destination : $uploadUrl")

        // ── SHA-1 checksum ─────────────────────────────────────────────────────
        val sha1Hex = java.security.MessageDigest.getInstance("SHA-1")
            .digest(chartFile.readBytes())
            .joinToString("") { "%02x".format(it) }

        // ── HTTP request ───────────────────────────────────────────────────────
        val basicAuth = "Basic " + Base64.getEncoder()
            .encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

        val client = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()

        val request = HttpRequest.newBuilder()
            .uri(URI.create(uploadUrl))
            .header("Authorization",   basicAuth)
            .header("Content-Type",    "application/gzip")
            .header("X-Checksum-Sha1", sha1Hex)
            .PUT(HttpRequest.BodyPublishers.ofFile(chartFile.toPath()))
            .build()

        val response = client.send(request, HttpResponse.BodyHandlers.ofString())

        // ── Response handling ──────────────────────────────────────────────────
        when (val status = response.statusCode()) {
            in 200..299 ->
                logger.lifecycle("Success     : HTTP $status — ${helm.packageName} published to '$repo'")
            401 -> throw GradleException(
                "HTTP 401 Unauthorized.\n" +
                "Check -PartifactoryUsername and -PartifactoryPassword (or API key)."
            )
            403 -> throw GradleException(
                "HTTP 403 Forbidden.\n" +
                "Verify that user '$username' has Deploy permission on Artifactory repository '$repo'."
            )
            409 -> logger.warn(
                "HTTP 409 Conflict — ${helm.packageName} already exists in '$repo'.\n" +
                "The auto-version counter only increments when a git tag exists for the current version.\n" +
                "Run './gradlew helmTag' (or push a tag manually) so the next build resolves a higher patch,\n" +
                "or enable 'Override Artifacts' in the Artifactory repository settings to allow re-upload."
            )
            else -> throw GradleException(
                "Publish failed with HTTP $status.\nResponse body:\n${response.body()}"
            )
        }
    }
}
