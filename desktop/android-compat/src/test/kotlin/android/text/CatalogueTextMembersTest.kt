package android.text

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import org.junit.jupiter.api.Test
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * INSTRUCTION 021, F2: every member of the text classes (`TextPaint`, `StaticLayout` and its `Builder`, `Layout`,
 * `Typeface`, `MetricAffectingSpan`, `Paint`'s text members, `Paint.FontMetrics`) that an extension of Keiyoushi's
 * catalogue references links on desktop, with the JVM descriptor the extension's code names. The list is the link
 * check's scan of the 33 extensions that reference these classes (index commit `190002b2bc`, 2 December 2026),
 * restated; Kotlin call sites in a test would not catch a wrong return type (`setTypeface` returns the typeface).
 */
class CatalogueTextMembersTest {

    private val methods = listOf(
        "android/graphics/Paint.setTextSize:(F)V",
        "android/graphics/Paint.getTextSize:()F",
        "android/graphics/Paint.setTypeface:(Landroid/graphics/Typeface;)Landroid/graphics/Typeface;",
        "android/graphics/Paint.setTextAlign:(Landroid/graphics/Paint\$Align;)V",
        "android/graphics/Paint.setTextScaleX:(F)V",
        "android/graphics/Paint.setLetterSpacing:(F)V",
        "android/graphics/Paint.getFontSpacing:()F",
        "android/graphics/Paint.getFontMetrics:()Landroid/graphics/Paint\$FontMetrics;",
        "android/graphics/Paint.measureText:(Ljava/lang/String;)F",
        "android/graphics/Paint.hasGlyph:(Ljava/lang/String;)Z",
        "android/graphics/Paint.<init>:(I)V",
        "android/graphics/Paint.<init>:(Landroid/graphics/Paint;)V",
        "android/graphics/Canvas.drawText:(Ljava/lang/String;FFLandroid/graphics/Paint;)V",
        "android/graphics/Typeface.create:(Landroid/graphics/Typeface;I)Landroid/graphics/Typeface;",
        "android/graphics/Typeface.createFromFile:(Ljava/io/File;)Landroid/graphics/Typeface;",
        "android/text/TextPaint.<init>:()V",
        "android/text/TextPaint.<init>:(I)V",
        "android/text/TextPaint.<init>:(Landroid/graphics/Paint;)V",
        "android/text/Layout.draw:(Landroid/graphics/Canvas;)V",
        "android/text/Layout.getHeight:()I",
        "android/text/StaticLayout.<init>:(Ljava/lang/CharSequence;Landroid/text/TextPaint;ILandroid/text/Layout\$Alignment;FFZ)V",
        "android/text/StaticLayout.getLineCount:()I",
        "android/text/StaticLayout\$Builder.obtain:(Ljava/lang/CharSequence;IILandroid/text/TextPaint;I)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.setAlignment:(Landroid/text/Layout\$Alignment;)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.setIncludePad:(Z)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.setHyphenationFrequency:(I)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.setBreakStrategy:(I)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.setLineSpacing:(FF)Landroid/text/StaticLayout\$Builder;",
        "android/text/StaticLayout\$Builder.build:()Landroid/text/StaticLayout;",
        "android/text/style/MetricAffectingSpan.<init>:()V",
        "android/text/SpannableString.<init>:(Ljava/lang/CharSequence;)V",
        "android/text/SpannableString.setSpan:(Ljava/lang/Object;III)V",
        "android/text/Html.fromHtml:(Ljava/lang/String;I)Landroid/text/Spanned;",
    )

    private val fields = listOf(
        "android/graphics/Typeface.DEFAULT:Landroid/graphics/Typeface;",
        "android/graphics/Typeface.DEFAULT_BOLD:Landroid/graphics/Typeface;",
        "android/graphics/Typeface.SERIF:Landroid/graphics/Typeface;",
        "android/graphics/Typeface.SANS_SERIF:Landroid/graphics/Typeface;",
        "android/text/Layout\$Alignment.ALIGN_NORMAL:Landroid/text/Layout\$Alignment;",
        "android/text/Layout\$Alignment.ALIGN_CENTER:Landroid/text/Layout\$Alignment;",
        "android/text/Layout\$Alignment.ALIGN_OPPOSITE:Landroid/text/Layout\$Alignment;",
        "android/text/TextPaint.bgColor:I",
        "android/graphics/Paint\$FontMetrics.top:F",
        "android/graphics/Paint\$FontMetrics.bottom:F",
        "android/graphics/Paint\$FontMetrics.ascent:F",
        "android/graphics/Paint\$FontMetrics.descent:F",
    )

    /** The subclasses extensions define must be able to override these (abstract or open, not final). */
    private val overridden = listOf(
        "android/text/style/MetricAffectingSpan.updateMeasureState:(Landroid/text/TextPaint;)V",
        "android/text/style/MetricAffectingSpan.updateDrawState:(Landroid/text/TextPaint;)V",
    )

    private fun descriptor(type: Class<*>): String = when {
        type == Void.TYPE -> "V"
        type == java.lang.Boolean.TYPE -> "Z"
        type == java.lang.Byte.TYPE -> "B"
        type == java.lang.Character.TYPE -> "C"
        type == java.lang.Short.TYPE -> "S"
        type == Integer.TYPE -> "I"
        type == java.lang.Long.TYPE -> "J"
        type == java.lang.Float.TYPE -> "F"
        type == java.lang.Double.TYPE -> "D"
        type.isArray -> "[" + descriptor(type.componentType)
        else -> "L" + type.name.replace('.', '/') + ";"
    }

    private fun Method.descriptor(): String =
        parameterTypes.joinToString("", "(", ")") { descriptor(it) } + descriptor(returnType)

    private fun hierarchy(owner: String): Sequence<Class<*>> =
        generateSequence(Class.forName(owner.replace('/', '.'))) { it.superclass } +
            Class.forName(owner.replace('/', '.')).interfaces.asSequence()

    /** Resolves `owner.name:descriptor` like the JVM (the owner, then its superclasses); null when it does not link. */
    private fun resolveMethod(reference: String): Method? {
        val (owner, rest) = reference.split('.', limit = 2)
        val (name, desc) = rest.split(':')
        return hierarchy(owner).flatMap { it.declaredMethods.asSequence() }
            .firstOrNull { it.name == name && it.descriptor() == desc && !Modifier.isPrivate(it.modifiers) }
    }

    private fun links(reference: String): Boolean {
        val (owner, rest) = reference.split('.', limit = 2)
        val (name, desc) = rest.split(':')
        if (name == "<init>") {
            return Class.forName(owner.replace('/', '.')).declaredConstructors.any { constructor ->
                !Modifier.isPrivate(constructor.modifiers) &&
                    constructor.parameterTypes.joinToString("", "(", ")V") { descriptor(it) } == desc
            }
        }
        return resolveMethod(reference) != null
    }

    private fun resolveField(reference: String): Field? {
        val (owner, rest) = reference.split('.', limit = 2)
        val (name, desc) = rest.split(':')
        return hierarchy(owner).flatMap { it.declaredFields.asSequence() }
            .firstOrNull { it.name == name && descriptor(it.type) == desc && Modifier.isPublic(it.modifiers) }
    }

    @Test
    fun `every text member the catalogue references links`() {
        withClue("methods that do not link") { methods.filterNot(::links).shouldBeEmpty() }
        withClue("fields that do not link") { fields.filter { resolveField(it) == null }.shouldBeEmpty() }
        withClue("methods an extension's subclass cannot override") {
            overridden.filter { reference ->
                resolveMethod(reference)?.let { Modifier.isFinal(it.modifiers) } ?: true
            }.shouldBeEmpty()
        }
    }
}
