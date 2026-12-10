package eu.kanade.presentation.manga.components

import io.kotest.matchers.collections.shouldBeUnique
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import org.junit.jupiter.api.Test

// KMK -->
class MarkdownBlocksTest {

    private val document = """
        ## v1.0

        - one
        - two
        - three

        1. first
        2. second

        Some text
    """.trimIndent()

    private val root = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(document)
    private val blocks = root.markdownBlocks().filter { it.node.type != MarkdownTokenTypes.EOL }

    private fun ASTNode.text() = getTextInNode(document).toString()

    @Test
    fun `each bullet of a top-level bullet list is a block, ordered lists stay whole`() {
        blocks.map { it.node.type } shouldContainExactly listOf(
            MarkdownElementTypes.ATX_2,
            MarkdownElementTypes.UNORDERED_LIST,
            MarkdownElementTypes.UNORDERED_LIST,
            MarkdownElementTypes.UNORDERED_LIST,
            MarkdownElementTypes.ORDERED_LIST,
            MarkdownElementTypes.PARAGRAPH,
        )
        blocks.subList(1, 4).map { it.node.children.single().text().trim() } shouldContainExactly
            listOf("- one", "- two", "- three")
        blocks[4].node.children.filter { it.type == MarkdownElementTypes.LIST_ITEM } shouldHaveSize 2
    }

    @Test
    fun `only the first bullet of a list has the block spacing before it`() {
        blocks.map { it.includeSpacer } shouldContainExactly listOf(true, true, false, false, true, true)
    }

    @Test
    fun `block start offsets are unique, as they're the lazy item keys`() {
        root.markdownBlocks().map { it.node.startOffset }.shouldBeUnique()
    }

    @Test
    fun `splitting leaves the parsed tree as it is`() {
        val list = root.children.single { it.type == MarkdownElementTypes.UNORDERED_LIST }
        val items = list.children.filter { it.type == MarkdownElementTypes.LIST_ITEM }

        blocks.subList(1, 4).map { it.node.children.single() } shouldContainExactly items
        items.forEach { it.parent shouldBeSameInstanceAs list }
        blocks[4].node shouldBeSameInstanceAs root.children.single { it.type == MarkdownElementTypes.ORDERED_LIST }
    }

    @Test
    fun `nested bullets stay in their parent's block`() {
        val nested = """
            - parent
              - child
            - sibling
        """.trimIndent()
        val nestedRoot = MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(nested)

        val nestedBlocks = nestedRoot.markdownBlocks()

        nestedBlocks shouldHaveSize 2
        nestedBlocks[0].node.children.single().children
            .any { it.type == MarkdownElementTypes.UNORDERED_LIST } shouldBe true
    }
}
// KMK <--
