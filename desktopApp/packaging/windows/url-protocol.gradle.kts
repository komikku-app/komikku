/*
 * komikku:// links (tracker logins redirect the browser there) and MDList's tachiyomisy:// ones open the app installed
 * from the .msi / .exe: the installer writes Software\Classes\komikku and Software\Classes\tachiyomisy (`URL Protocol`,
 * `shell\open\command` = "<install dir>\Komikku.exe" "%1") under HKCU for our per-user install (HKLM if it ever
 * becomes per-machine, as jpackage's own keys do), one component each. Windows Installer then keeps the path current
 * in an upgrade and removes the keys with the app.
 *
 * jpackage takes extra WiX only as a main.wxs in its `--resource-dir`, and Compose either passes its own (empty on
 * Windows) resource folder after any extra argument (up to 1.12) or none at all (1.13). So jpackage first runs as
 * Compose runs it, keeping its working folder (`--temp`) for the main.wxs it wrote; that file gets the component
 * below, and jpackage runs again with Compose's own argument file (build/compose/tmp/<task>.args.txt), a resource
 * folder holding it and, as --input, a copy of the
 * input taken from the first run's app image (Compose has deleted its own by then). The build fails when
 * jpackage's main.wxs has no single place for the component. When the second run cannot start (a path in the
 * arguments is gone), fails or does not report using it, what happens depends on the build:
 * - a branch build (`packageMsi` / `packageExe`, CI without a release): the first run's installer (without the
 *   handler) is kept with a warning and the end of the second run's log; the Windows smoke test then fails on the
 *   missing registration;
 * - a release build (`packageReleaseMsi` / `packageReleaseExe`, or any Windows package task with
 *   `-Pkomikku.requireUrlProtocol=true`, which the workflow passes when the run attaches to a release): the task
 *   fails and no installer is left, so a release never ships one on which tracker logins need the paste fallback
 *   (REVIEW_REDIRECT.md 4.2). CI run 46469503188 showed the second run working on a Windows runner.
 */

/** The flag that makes the fallback an error for every Windows package task (the release tasks always do). */
val requireUrlProtocolFlag = "komikku.requireUrlProtocol"

/**
 * Whether the task [taskName] must fail instead of keeping an installer without the handler. [flag] is the property's
 * value: `true` / `false` in any case, anything else is an error (a typo must not turn the check off silently).
 */
fun handlerRequired(taskName: String, flag: String?): Boolean {
    val requested = flag?.let {
        it.lowercase().toBooleanStrictOrNull() ?: throw GradleException("-P$requireUrlProtocolFlag must be true or false, not '$it'")
    } ?: false
    return taskName.startsWith("packageRelease") || requested
}

/** Scheme to the GUID of its component; fixed: a component's GUID must not change while its key path stays the same. */
val urlProtocolComponents = mapOf(
    "komikku" to "7DF08F26-883C-4AB7-A411-CA98DA965EAB",
    "tachiyomisy" to "316CD41F-1903-40EF-848E-BC30C8AD0C5B",
)

fun componentId(scheme: String) = if (scheme == "komikku") "KmkUrlProtocol" else "KmkUrlProtocol_$scheme"

fun registryComponent(scheme: String, guid: String) = """
      <Component Id="${componentId(scheme)}" Guid="$guid">
        <RegistryKey Root="${'$'}(var.KmkUrlProtocolRoot)" Key="Software\Classes\$scheme">
          <RegistryValue Type="string" Value="URL:Komikku" KeyPath="yes"/>
          <RegistryValue Name="URL Protocol" Type="string" Value=""/>
          <RegistryValue Key="shell\open\command" Type="string" Value="&quot;[INSTALLDIR]${'$'}(var.JpAppName).exe&quot; &quot;%1&quot;"/>
        </RegistryKey>
      </Component>
""".removePrefix("\n")

val urlProtocolComponent = """
    <?ifdef JpIsSystemWide ?>
      <?define KmkUrlProtocolRoot = "HKLM" ?>
    <?else?>
      <?define KmkUrlProtocolRoot = "HKCU" ?>
    <?endif?>
    <DirectoryRef Id="INSTALLDIR">
""" +
    urlProtocolComponents.entries.joinToString("") { (scheme, guid) -> registryComponent(scheme, guid) } +
    """    </DirectoryRef>
"""

fun addUrlProtocol(mainWxs: String): String {
    val featureAnchor = "<ComponentGroupRef Id=\"FileAssociations\"/>"
    val productEnd = "  </Product>"
    for (anchor in listOf(featureAnchor, productEnd)) {
        check(mainWxs.split(anchor).size == 2) {
            "jpackage's main.wxs has ${mainWxs.split(anchor).size - 1} '$anchor'; update desktopApp/packaging/windows"
        }
    }
    for (scheme in urlProtocolComponents.keys) {
        check("Software\\Classes\\$scheme" !in mainWxs) { "jpackage's main.wxs already registers $scheme://" }
    }
    val refs = urlProtocolComponents.keys.joinToString("") { "\n      <ComponentRef Id=\"${componentId(it)}\"/>" }
    return mainWxs
        .replace(featureAnchor, "$featureAnchor$refs")
        .replace(productEnd, "${urlProtocolComponent.trimEnd()}\n$productEnd")
}

tasks.named { it in setOf("packageMsi", "packageExe", "packageReleaseMsi", "packageReleaseExe") }.configureEach {
    val work = temporaryDir
    val jpackageTemp = work.resolve("jpackage")
    val composeArgs = layout.buildDirectory.file("compose/tmp/$name.args.txt")
    val extension = name.takeLast(3).lowercase()
    val failWithoutHandler = handlerRequired(name, providers.gradleProperty(requireUrlProtocolFlag).orNull)
    // So that adding the flag re-runs a task that already ran (an up-to-date one would keep an installer without the handler)
    inputs.property(requireUrlProtocolFlag, failWithoutHandler)
    @Suppress("UNCHECKED_CAST")
    (property("freeArgs") as ListProperty<String>).addAll("--temp", jpackageTemp.path)
    // jpackage refuses a folder that is not empty
    doFirst { jpackageTemp.deleteRecursively() }
    doLast {
        val installer = outputs.files.asFileTree.matching { include("**/*.$extension") }.files.singleOrNull()
            ?: error("$name did not build one .$extension")
        val mainWxs = jpackageTemp.resolve("config/main.wxs")
        check(mainWxs.isFile) { "$name: jpackage left no $mainWxs" }
        val resources = work.resolve("resources").apply {
            deleteRecursively()
            mkdirs()
        }
        resources.resolve("main.wxs").writeText(addUrlProtocol(mainWxs.readText()))

        // One argument per line, values quoted; the folder after --resource-dir becomes ours (added when Compose passes
        // none, as 1.13 does on Windows), --temp is dropped
        val args = composeArgs.get().asFile.readLines().filter { it.isNotBlank() }
        fun valueOf(option: String) = args.indexOf(option).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
            ?.removeSurrounding("\"")
        fun quoted(file: File) = "\"${file.absolutePath.replace('\\', '/')}\""
        // Compose deletes its --input folder (build/compose/tmp/<task>/libs) once its jpackage run ends. That run's
        // app image in --temp holds a copy: the input's files plus the launcher's .cfg and .jpackage.xml
        val input = work.resolve("input")
        val inputProblem = valueOf("--input")?.let {
            input.deleteRecursively()
            val appName = valueOf("--name") ?: error("$name: Compose passed jpackage no --name")
            val imageApp = jpackageTemp.resolve("images/win-msi.image/$appName/app")
            val generated = setOf("$appName.cfg", ".jpackage.xml")
            val mainJar = valueOf("--main-jar")
            when {
                !imageApp.isDirectory -> "found no app image in $imageApp"
                else -> {
                    imageApp.listFiles()!!.filter { it.name !in generated }.forEach {
                        it.copyRecursively(input.resolve(it.name))
                    }
                    "has no --main-jar $mainJar in $input".takeIf { mainJar == null || !input.resolve(mainJar).isFile }
                }
            }
        }
        val pathOptions = setOf(
            "--runtime-image",
            "--app-image",
            "--icon",
            "--license-file",
            "--file-associations",
            "--app-content",
        )
        val rewritten = mutableListOf<String>()
        val missing = mutableListOf<String>()
        var i = 0
        var replaced = false
        while (i < args.size) {
            val option = args[i]
            when (option) {
                "--temp" -> i++
                "--resource-dir" -> {
                    rewritten += option
                    rewritten += quoted(resources)
                    replaced = true
                    i++
                }
                "--input" -> {
                    rewritten += option
                    rewritten += quoted(input)
                    i++
                }
                in pathOptions -> {
                    val value = args.getOrNull(i + 1) ?: error("$name: $option without a value")
                    if (!File(value.removeSurrounding("\"")).exists()) missing += "$option $value"
                    rewritten += option
                    rewritten += value
                    i++
                }
                else -> rewritten += option
            }
            i++
        }
        if (!replaced) {
            rewritten += "--resource-dir"
            rewritten += quoted(resources)
        }
        if ("--verbose" !in rewritten) rewritten += "--verbose"
        val argsFile = work.resolve("jpackage-url-protocol.args.txt")
        argsFile.writeText(rewritten.joinToString("\n", postfix = "\n"))

        val plainInstaller = work.resolve("plain-${installer.name}")
        plainInstaller.delete()
        check(installer.renameTo(plainInstaller)) { "$name: could not move $installer aside" }
        jpackageTemp.deleteRecursively()
        val log = work.resolve("jpackage-url-protocol.log").apply { delete() }
        val failure = when {
            inputProblem != null -> "was not run: the --input copy $inputProblem"
            missing.isNotEmpty() -> "was not run: missing ${missing.joinToString()}"
            else -> {
                @Suppress("UNCHECKED_CAST")
                val javaHome = (property("javaHome") as Property<String>).get()
                // bin also holds jpackage.dll on Windows
                val jpackage = listOf("jpackage.exe", "jpackage").map { File(javaHome, "bin/$it") }
                    .firstOrNull { it.isFile } ?: error("$name: no jpackage in $javaHome/bin")
                val wix = (property("wixToolsetDir") as DirectoryProperty).orNull?.asFile
                val process = ProcessBuilder(jpackage.path, "@${argsFile.path}").redirectErrorStream(true).apply {
                    if (wix != null) {
                        environment()["PATH"] = wix.path + File.pathSeparator + (System.getenv("PATH") ?: "")
                    }
                }.start()
                log.writeText(process.inputStream.bufferedReader().readText())
                when {
                    process.waitFor() != 0 -> "exited with ${process.exitValue()}"
                    "(loaded from main.wxs)" !in log.readText() -> "did not use the komikku:// main.wxs"
                    !installer.isFile -> "did not write $installer"
                    else -> null
                }
            }
        }
        input.deleteRecursively()
        if (failure == null) {
            plainInstaller.delete()
        } else {
            val logTail = if (log.isFile) {
                " Last lines of $log:\n" + log.readLines().takeLast(60).joinToString("\n")
            } else {
                ""
            }
            if (failWithoutHandler) {
                // A release: no installer at all rather than one without the handler
                installer.delete()
                plainInstaller.delete()
                throw GradleException(
                    "$name: jpackage with the komikku:// main.wxs $failure, and a release installer must have " +
                        "the komikku:// handler (-P$requireUrlProtocolFlag=true or a packageRelease* task); " +
                        "deleted the installer.$logTail",
                )
            }
            // The installer without the komikku:// handler is kept; the smoke test reports the missing registration
            installer.delete()
            check(plainInstaller.renameTo(installer)) { "$name: could not restore $installer" }
            logger.warn(
                "warning: $name: jpackage with the komikku:// main.wxs $failure; kept the installer without the " +
                    "komikku:// handler.$logTail",
            )
        }
    }
}
