package app.komikku.desktop.extension.linkcheck

import app.komikku.desktop.compat.UnsupportedOnDesktop
import app.komikku.desktop.extension.ExtensionPackage
import app.komikku.desktop.extension.ExtensionPackageResult
import app.komikku.desktop.extension.ExtensionPaths
import app.komikku.desktop.extension.ExtensionRuntime
import app.komikku.desktop.extension.apk.ApkInspector
import app.komikku.desktop.extension.loader.ExtensionClassLoader
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Prepares the host for creating extension sources: extensions resolve the app's `Application` and network helper from
 * Injekt in their constructors. The desktop app provides it (`META-INF/services`), so `--create-sources` works on the
 * app's class path only (`:desktopApp:extensionLinkCheck`, or the packaged app's `lib/app` jars).
 */
interface ExtensionHostEnvironment {
    /**
     * Called once, before the first source is created, with an empty data folder for the run. The host's network
     * refuses every request that does not go to loopback from then on (REVIEW_STEP_TEXT_CLASSES.md finding 5): the
     * check makes no request, and requests made by extension code are refused and reported ([refusedRequests]).
     */
    fun prepare(dataDir: File)

    /** The requests refused since the last call (method and host), for the extension checked in between. */
    fun refusedRequests(): List<String> = emptyList()
}

/**
 * The link check's per-extension checks beyond the references (`LinkCheckMain`'s `--verify`, `--create-sources`,
 * `--build-clients` and `--compat-usage`), each written as one line of the report after the extension's link check
 * (see [CatalogueSummary]):
 *
 * - `Verification: <n> verified, <n> rejected, <n> unresolved`: every class of the converted jar loaded and linked
 *   (the JVM's verifier), like the self-test;
 * - `Sources: <n> created` / `Sources: unsupported on desktop: needs <class.member>` / `Sources: failed: <cause>` /
 *   `Sources: not an extension: <reason>`: the sources instantiated like the extension manager does;
 * - `Clients: <n> of <n> built` / `Clients: unsupported on desktop: needs <class.member> (<source>)` /
 *   `Clients: failed: <cause> (<source>)`: after the sources were created, the HTTP client of every `HttpSource`
 *   built (its `client`). INSTRUCTION 021: an extension whose sources are created can still be unusable as a whole
 *   when building its client fails;
 * - `Network: <n> requests refused (<method host>, …)`: the check makes no request, and the host refuses every request
 *   extension code makes while its sources or clients are created ([ExtensionHostEnvironment.prepare]); this line
 *   shows an extension that needs the network at creation;
 * - `Compat classes used: <classes>`: the compat layer's classes the extension references (`COMPAT_REGISTRY.md`).
 */
class ExtensionChecks(
    private val verify: Boolean,
    private val createSources: Boolean,
    private val compatUsage: Boolean,
    private val hostClassLoader: ClassLoader,
    private val dataDir: File,
    private val sourceTimeoutSeconds: Long = 60,
    /** Also build each HTTP source's client after creating the sources (implies [createSources]). */
    private val buildClients: Boolean = false,
    /** How long a timed-out check's thread is given to stop after it was interrupted. */
    private val stopWaitSeconds: Long = 5,
) {

    private val instantiate = createSources || buildClients

    private var environment: ExtensionHostEnvironment? = null

    /**
     * Checks whose thread did not stop after their timeout (a thread cannot be killed). Their requests are refused like
     * every other; past [MAX_STUCK] of them the remaining extensions are not instantiated, so they cannot pile up.
     */
    private var stuckThreads = 0

    /** The compat layer's classes: those the host loads from the jar (or folder) of `:desktop:android-compat`. */
    private val compatLocation: String = UnsupportedOnDesktop::class.java.protectionDomain.codeSource.location.toString()

    private val compatClasses = HashMap<String, Boolean>()

    /** For [LinkChecker]'s `trackHostClass`: whether [internalName] is a compat class. */
    fun isCompatClass(internalName: String): Boolean = compatClasses.getOrPut(internalName) {
        hostClassLoader.getResource("$internalName.class")?.toString()?.contains(compatLocation.removePrefix("file:")) == true
    }

    /** Appends the enabled checks' lines for the extension [apk] (`null` for a jar input) converted to [jar]. */
    fun appendTo(out: StringBuilder, apk: File?, jar: File, links: LinkCheckReport) {
        if (verify) {
            val verification = ExtensionRuntime.verifyClasses(jar, hostClassLoader)
            out.appendLine(
                "Verification: ${verification.verified} verified, ${verification.rejected.size} rejected, " +
                    "${verification.unresolved.size} unresolved",
            )
            verification.rejected.take(LISTED).forEach { out.appendLine("  rejected: $it") }
            verification.unresolved.take(LISTED).forEach { out.appendLine("  unresolved: $it") }
        }
        if (instantiate && apk != null) sources(apk, jar).forEach(out::appendLine)
        if (compatUsage) {
            val used = links.usedHostClasses.map { it.substringBefore('$').replace('/', '.') }.distinct().sorted()
            out.appendLine("Compat classes used: ${used.joinToString().ifEmpty { "none" }}")
        }
    }

    /** The `Sources:` line and, with [buildClients], the `Clients:` line once the sources were created. */
    private fun sources(apk: File, jar: File): List<String> {
        val extension = when (
            val result = runCatching { ExtensionPackage.from(ApkInspector.inspect(apk)) }.getOrElse { e ->
                ExtensionPackageResult.Rejected("${e.message}")
            }
        ) {
            is ExtensionPackageResult.Rejected -> return listOf("Sources: not an extension: ${result.reason.firstLine()}")
            is ExtensionPackageResult.Valid -> result.extension
        }
        if (stuckThreads >= MAX_STUCK) return listOf("Sources: skipped: $stuckThreads earlier checks did not stop after their timeout")
        val environment = environment
            ?: (
                java.util.ServiceLoader.load(ExtensionHostEnvironment::class.java, hostClassLoader).firstOrNull()
                    ?: error("--create-sources needs the desktop app's class path (:desktopApp:extensionLinkCheck)")
                ).also {
                it.prepare(File(dataDir, "app").apply { mkdirs() })
                this.environment = it
            }
        environment.refusedRequests()
        val loader = ExtensionClassLoader(
            jar,
            hostClassLoader,
            extensionDataDir = ExtensionPaths.packageFile(File(dataDir, ExtensionRuntime.DATA_FOLDER), extension.pkgName),
        )
        val executor = Executors.newSingleThreadExecutor { Thread(it, "linkcheck-sources").apply { isDaemon = true } }
        val lines = try {
            val sources = executor.submit<List<Source>> {
                ExtensionRuntime.instantiateSources(extension.sourceClassNames, loader)
            }.get(sourceTimeoutSeconds, TimeUnit.SECONDS)
            val lines = mutableListOf("Sources: ${sources.size} created")
            if (buildClients && sources.isNotEmpty()) lines += "Clients: ${clients(sources, executor)}"
            lines
        } catch (e: ExecutionException) {
            mutableListOf("Sources: ${failure(e)}")
        } catch (_: TimeoutException) {
            mutableListOf("Sources: failed: no result after $sourceTimeoutSeconds s")
        } finally {
            executor.shutdownNow()
            if (!executor.awaitTermination(stopWaitSeconds, TimeUnit.SECONDS)) stuckThreads++
            loader.close()
        }
        val refused = environment.refusedRequests()
        if (refused.isNotEmpty()) {
            lines += "Network: ${refused.size} requests refused (${refused.distinct().take(LISTED).joinToString()})"
        }
        return lines
    }

    /** Gets every HTTP source's `client` on [executor] (the thread the sources were created on), stopping at the first failure. */
    private fun clients(sources: List<Source>, executor: ExecutorService): String {
        val http = sources.filterIsInstance<HttpSource>()
        for (source in http) {
            try {
                executor.submit<Any> { source.client }.get(sourceTimeoutSeconds, TimeUnit.SECONDS)
            } catch (e: ExecutionException) {
                return "${failure(e)} (${runCatching { source.name }.getOrDefault(source.javaClass.name)})"
            } catch (_: TimeoutException) {
                // Not `source.name`: extension code, on this thread, while the source's own thread is still busy
                return "failed: no result after $sourceTimeoutSeconds s (${source.javaClass.name})"
            }
        }
        return "${http.size} of ${http.size} built"
    }

    /** `unsupported on desktop: needs <member>` when an [UnsupportedOnDesktop] caused [e], else `failed: <root cause>`. */
    private fun failure(e: ExecutionException): String {
        val chain = generateSequence(e.cause) { it.cause }.toList()
        return chain.filterIsInstance<UnsupportedOnDesktop>().firstOrNull()?.let { "unsupported on desktop: needs ${it.needs}" }
            ?: "failed: ${chain.last().toString().firstLine()}"
    }

    private fun String.firstLine(): String = lineSequence().first()

    private companion object {
        const val LISTED = 3
        const val MAX_STUCK = 8
    }
}
