package app.komikku.desktop.extension.testing

import com.android.dx.command.dexer.DxContext
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import com.android.dx.command.dexer.Main as Dx

/**
 * Generates tiny extension classes with ASM (Java 8 class files, which AOSP `dx` can convert), jars
 * and dex files for the extension pipeline tests.
 */
object FixtureClasses {

    private const val SOURCE = "eu/kanade/tachiyomi/source/Source"

    /**
     * A class implementing `eu.kanade.tachiyomi.source.Source` with constant `id`, `name`, `lang`
     * and `supportsLatest = false`. The suspend members are left abstract (never called by the
     * loader); it only needs to be instantiated and identified. With [constructorCall] (`owner` to `method`), the
     * constructor also calls that static `()V` method.
     */
    fun source(
        internalName: String,
        id: Long,
        name: String,
        lang: String = "en",
        constructorCall: Pair<String, String>? = null,
    ): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", arrayOf(SOURCE))
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
            constructorCall?.let { (owner, method) -> visitMethodInsn(Opcodes.INVOKESTATIC, owner, method, "()V", false) }
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getId", "()J", null, null).apply {
            visitCode()
            visitLdcInsn(id)
            visitInsn(Opcodes.LRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        mapOf("getName" to name, "getLang" to lang).forEach { (method, value) ->
            writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()Ljava/lang/String;", null, null).apply {
                visitCode()
                visitLdcInsn(value)
                visitInsn(Opcodes.ARETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getSupportsLatest", "()Z", null, null).apply {
            visitCode()
            visitInsn(Opcodes.ICONST_0)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * A class implementing `eu.kanade.tachiyomi.source.CatalogueSource` (constant `id`, `name`, `lang = "en"`,
     * `supportsLatest = false`) whose `getPopularManga` and `getSearchManga` first call the static `()V` method
     * [missingCall] (`owner` to `method`): with an owner the app does not have, browsing or searching the source fails
     * with the JVM's `NoClassDefFoundError` at run time, as a converted extension does when it reaches a class the
     * compat layer lacks (INSTRUCTION 037). Loading and instantiating it does not touch the owner.
     */
    fun catalogueSourceCalling(internalName: String, id: Long, name: String, missingCall: Pair<String, String>): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(
            Opcodes.V1_8,
            Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER,
            internalName,
            null,
            "java/lang/Object",
            arrayOf("eu/kanade/tachiyomi/source/CatalogueSource"),
        )
        writer.constructor("java/lang/Object")
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getId", "()J", null, null).apply {
            visitCode()
            visitLdcInsn(id)
            visitInsn(Opcodes.LRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        mapOf("getName" to name, "getLang" to "en").forEach { (method, value) ->
            writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()Ljava/lang/String;", null, null).apply {
                visitCode()
                visitLdcInsn(value)
                visitInsn(Opcodes.ARETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getSupportsLatest", "()Z", null, null).apply {
            visitCode()
            visitInsn(Opcodes.ICONST_0)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        listOf(
            "getPopularManga" to "(ILkotlin/coroutines/Continuation;)Ljava/lang/Object;",
            "getSearchManga" to
                "(ILjava/lang/String;Leu/kanade/tachiyomi/source/model/FilterList;Lkotlin/coroutines/Continuation;)Ljava/lang/Object;",
        ).forEach { (method, descriptor) ->
            writer.visitMethod(Opcodes.ACC_PUBLIC, method, descriptor, null, null).apply {
                visitCode()
                visitMethodInsn(Opcodes.INVOKESTATIC, missingCall.first, missingCall.second, "()V", false)
                visitInsn(Opcodes.ACONST_NULL)
                visitInsn(Opcodes.ARETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * A subclass of `eu.kanade.tachiyomi.source.online.HttpSource` named [name], whose `client` getter first calls
     * the static `()V` method [clientCall] (`owner` to `method`) when given, then returns a new `OkHttpClient`, as a
     * source whose client adds an interceptor that cannot load fails there (INSTRUCTION 021). Its other abstract
     * members are left unimplemented (never called by the link check).
     */
    fun httpSource(internalName: String, name: String, clientCall: Pair<String, String>? = null): ByteArray {
        val superName = "eu/kanade/tachiyomi/source/online/HttpSource"
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, internalName, null, superName, null)
        writer.constructor(superName)
        mapOf("getName" to name, "getLang" to "en", "getBaseUrl" to "https://example.invalid").forEach { (method, value) ->
            writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()Ljava/lang/String;", null, null).apply {
                visitCode()
                visitLdcInsn(value)
                visitInsn(Opcodes.ARETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getSupportsLatest", "()Z", null, null).apply {
            visitCode()
            visitInsn(Opcodes.ICONST_0)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "getClient", "()Lokhttp3/OkHttpClient;", null, null).apply {
            visitCode()
            clientCall?.let { (owner, method) -> visitMethodInsn(Opcodes.INVOKESTATIC, owner, method, "()V", false) }
            visitTypeInsn(Opcodes.NEW, "okhttp3/OkHttpClient")
            visitInsn(Opcodes.DUP)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "okhttp3/OkHttpClient", "<init>", "()V", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * An empty public class [internalName] (with a no-argument constructor) whose static `touch()`
     * calls `owner.method` with descriptor [descriptor] statically: used to reference a missing
     * symbol for the link checker.
     */
    fun classCalling(internalName: String, owner: String, method: String, descriptor: String): ByteArray =
        classCallingInOrder(internalName, listOf(owner to method), descriptor)

    /**
     * A public class [internalName] whose static `touch()` calls the static methods [calls] (`owner` to `method`, each
     * with [descriptor]) one after the other: a class used by a later call is only loaded when that call runs.
     */
    fun classCallingInOrder(internalName: String, calls: List<Pair<String, String>>, descriptor: String = "()V"): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, internalName, null, "java/lang/Object", null)
        writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "touch", "()V", null, null).apply {
            visitCode()
            calls.forEach { (owner, method) -> visitMethodInsn(Opcodes.INVOKESTATIC, owner, method, descriptor, false) }
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /** An empty public class [internalName] with a no-argument constructor. */
    fun emptyClass(internalName: String, superName: String = "java/lang/Object"): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, internalName, null, superName, null)
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * Classes under [packagePath] whose methods need stack map frames, like real (R8-built) extensions: `Base`, its
     * subclasses `First` / `Second` and `Branches`, whose static `fromHost(Z)I` merges an `Integer` and a `Long` and
     * calls `Number.intValue()` on the result (common superclass on the host class path) and `fromExtension(Z)I`
     * merges a `First` and a `Second` and calls `Base.value()` (common superclass among the extension's classes).
     * `zeroDuration()J` returns Kotlin's `Duration.ZERO` through its mangled getter `getZERO-UwyO8pc` (a '-' name).
     * Also `Singleton extends Base`, built like a Kotlin `object` after R8 ([inlinedConstructorSingleton]), and
     * `Derived extends First`, whose constructor calls `Object.<init>` directly ([inlinedSuperConstructor]). Written
     * without frames (dx drops them anyway); dex2jar's output of them fails verification unless frames are computed with
     * the right common superclasses and the inlined constructor is replaced.
     */
    fun branching(packagePath: String): Map<String, ByteArray> {
        val base = "$packagePath/Base"
        val first = "$packagePath/First"
        val second = "$packagePath/Second"
        val branches = "$packagePath/Branches"
        val baseClass = ClassWriter(ClassWriter.COMPUTE_MAXS).apply {
            visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, base, null, "java/lang/Object", null)
            constructor("java/lang/Object")
            visitMethod(Opcodes.ACC_PUBLIC, "value", "()I", null, null).apply {
                visitCode()
                visitInsn(Opcodes.ICONST_3)
                visitInsn(Opcodes.IRETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
            visitEnd()
        }.toByteArray()
        val branchesClass = ClassWriter(ClassWriter.COMPUTE_MAXS).apply {
            visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_SUPER, branches, null, "java/lang/Object", null)
            constructor("java/lang/Object")
            branchingMethod("fromHost", "java/lang/Number", "intValue") { choice ->
                if (choice) {
                    visitInsn(Opcodes.ICONST_1)
                    visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false)
                } else {
                    visitInsn(Opcodes.LCONST_1)
                    visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false)
                }
            }
            // A host method whose name has a '-' (Kotlin mangles getters of inline classes)
            visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "zeroDuration", "()J", null, null).apply {
                visitCode()
                visitFieldInsn(Opcodes.GETSTATIC, "kotlin/time/Duration", "Companion", "Lkotlin/time/Duration\$Companion;")
                visitMethodInsn(Opcodes.INVOKEVIRTUAL, "kotlin/time/Duration\$Companion", "getZERO-UwyO8pc", "()J", false)
                visitInsn(Opcodes.LRETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
            branchingMethod("fromExtension", base, "value") { choice ->
                val type = if (choice) first else second
                visitTypeInsn(Opcodes.NEW, type)
                visitInsn(Opcodes.DUP)
                visitMethodInsn(Opcodes.INVOKESPECIAL, type, "<init>", "()V", false)
            }
            visitEnd()
        }.toByteArray()
        return mapOf(
            base to baseClass,
            first to emptyClass(first, base),
            second to emptyClass(second, base),
            branches to branchesClass,
            "$packagePath/Singleton" to inlinedConstructorSingleton("$packagePath/Singleton", base),
            "$packagePath/Derived" to inlinedSuperConstructor("$packagePath/Derived", first),
        )
    }

    /**
     * `class <name> extends <superName>` (not a direct subclass of `Object`) after R8 inlined the constructors above
     * it: `<init>(I)V` calls `Object.<init>` on `this` directly (invalid on the JVM, accepted by ART and by dx; MangaDex
     * has these), then stores its argument in `number`, which `number()I` returns.
     */
    private fun inlinedSuperConstructor(name: String, superName: String): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER, name, null, superName, null)
        writer.visitField(Opcodes.ACC_PRIVATE or Opcodes.ACC_FINAL, "number", "I", null, null).visitEnd()
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
            visitVarInsn(Opcodes.ALOAD, 0)
            visitVarInsn(Opcodes.ILOAD, 1)
            visitFieldInsn(Opcodes.PUTFIELD, name, "number", "I")
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC, "number", "()I", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitFieldInsn(Opcodes.GETFIELD, name, "number", "I")
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * `class <name> extends <superName>` (`superName` has `<init>()V`) that creates an instance of itself in its own
     * constructor after R8 inlined that instance's constructor (review M3, finding 2): `<init>(I)V` calls
     * `superName.<init>()` on `this`, then stores `new <name>` constructed by `superName.<init>()` directly (invalid on
     * the JVM, accepted by ART and by dx) in `child`, and its argument in `number`. `childNumber()I` returns
     * `child.number` (0), `number()I` the argument.
     */
    fun selfConstructing(name: String, superName: String): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER, name, null, superName, null)
        writer.visitField(Opcodes.ACC_PUBLIC, "child", "L$name;", null, null).visitEnd()
        writer.visitField(Opcodes.ACC_PRIVATE, "number", "I", null, null).visitEnd()
        writer.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(I)V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
            visitVarInsn(Opcodes.ALOAD, 0)
            visitTypeInsn(Opcodes.NEW, name)
            visitInsn(Opcodes.DUP)
            visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
            visitFieldInsn(Opcodes.PUTFIELD, name, "child", "L$name;")
            visitVarInsn(Opcodes.ALOAD, 0)
            visitVarInsn(Opcodes.ILOAD, 1)
            visitFieldInsn(Opcodes.PUTFIELD, name, "number", "I")
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        for ((method, owner) in listOf("number" to "this", "childNumber" to "child")) {
            writer.visitMethod(Opcodes.ACC_PUBLIC, method, "()I", null, null).apply {
                visitCode()
                visitVarInsn(Opcodes.ALOAD, 0)
                if (owner == "child") visitFieldInsn(Opcodes.GETFIELD, name, "child", "L$name;")
                visitFieldInsn(Opcodes.GETFIELD, name, "number", "I")
                visitInsn(Opcodes.IRETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /**
     * A Kotlin `object` after R8 inlined its constructors: `class <name> extends <superName>`, whose static initialiser
     * creates `INSTANCE` with `new <name>` constructed by `Object.<init>` directly (invalid on the JVM, accepted by
     * ART and by dx), and whose static `value()I` returns `INSTANCE.value()` (`superName` declares `value()I`).
     */
    private fun inlinedConstructorSingleton(name: String, superName: String): ByteArray {
        val writer = ClassWriter(ClassWriter.COMPUTE_MAXS)
        writer.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC or Opcodes.ACC_FINAL or Opcodes.ACC_SUPER, name, null, superName, null)
        writer.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC or Opcodes.ACC_FINAL, "INSTANCE", "L$name;", null, null).visitEnd()
        writer.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null).apply {
            visitCode()
            visitTypeInsn(Opcodes.NEW, name)
            visitInsn(Opcodes.DUP)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
            visitFieldInsn(Opcodes.PUTSTATIC, name, "INSTANCE", "L$name;")
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "instanceValue", "()I", null, null).apply {
            visitCode()
            visitFieldInsn(Opcodes.GETSTATIC, name, "INSTANCE", "L$name;")
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, superName, "value", "()I", false)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        writer.visitEnd()
        return writer.toByteArray()
    }

    /** `static int <name>(boolean)`: `(flag ? <push true> : <push false>).<call>()` through a local variable. */
    private fun ClassWriter.branchingMethod(
        name: String,
        owner: String,
        call: String,
        push: MethodVisitor.(Boolean) -> Unit,
    ) {
        visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, name, "(Z)I", null, null).apply {
            visitCode()
            val otherwise = Label()
            val merge = Label()
            visitVarInsn(Opcodes.ILOAD, 0)
            visitJumpInsn(Opcodes.IFEQ, otherwise)
            push(true)
            visitVarInsn(Opcodes.ASTORE, 1)
            visitJumpInsn(Opcodes.GOTO, merge)
            visitLabel(otherwise)
            push(false)
            visitVarInsn(Opcodes.ASTORE, 1)
            visitLabel(merge)
            visitVarInsn(Opcodes.ALOAD, 1)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, owner, call, "()I", false)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
    }

    private fun ClassWriter.constructor(superName: String) {
        visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
    }

    /** Writes a jar with [classes] (internal name → class file bytes). */
    fun jar(file: File, classes: Map<String, ByteArray>) {
        JarOutputStream(file.outputStream()).use { jar ->
            classes.forEach { (name, bytes) ->
                jar.putNextEntry(JarEntry("$name.class"))
                jar.write(bytes)
                jar.closeEntry()
            }
        }
    }

    /** Converts the class files of [jar] to a `classes.dex` with AOSP dx (bundled by dex2jar). */
    fun dex(jar: File, workDir: File): ByteArray {
        val output = File(workDir, "classes.dex")
        val arguments = Dx.Arguments(DxContext()).apply {
            parseFlags(arrayOf("--output=${output.absolutePath}", "--min-sdk-version=26", jar.absolutePath))
            fileNames = arrayOf(jar.absolutePath)
            makeOptionsObjects()
        }
        val exitCode = Dx(DxContext()).runDx(arguments)
        check(exitCode == 0 && output.isFile) { "dx failed with exit code $exitCode" }
        return output.readBytes()
    }
}
