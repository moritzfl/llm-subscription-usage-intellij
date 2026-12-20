package de.moritzf.quota.idea.completion

import com.intellij.codeInsight.inline.completion.session.InlineCompletionContext
import com.intellij.codeInsight.inline.completion.testInlineCompletion
import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.runInEdtAndWait
import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import de.moritzf.quota.idea.settings.InlinePreferences

/** Java sources stay closed: a matching open file must never mask a failed PSI lookup. */
class JavaEditorFixtureTest : BasePlatformTestCase() {
    override fun runInDispatchThread() = false

    fun testDisabledCommentsRespectPsiBeyondTheCapturedPrefix() = runInEdtAndWait {
        val body = "earlier words ".repeat(300)
        val rules = CompletionFiles(InlinePreferences(comments = false))
        for ((text, allowed) in
            listOf(
                "class Checkout { /* $body<caret> more */ }" to false,
                "class Checkout { // $body<caret>\n}" to false,
                "class Checkout { /* $body */<caret> }" to true,
            )) {
            myFixture.configureByText("Checkout.java", text)
            val editor = myFixture.editor
            PsiDocumentManager.getInstance(project).commitAllDocuments()
            val pos = editor.caretModel.offset
            assertEquals(
                allowed,
                rules.localContext(myFixture.file, editor.document, pos, 3072) != null,
            )
            assertNotNull(
                CompletionFiles(InlinePreferences())
                    .localContext(myFixture.file, editor.document, pos, 3072),
            )
        }
    }

    fun testResolvedMethodAndPairedParenthesis() {
        val prices =
            "public class PriceBook {\n" +
                "    // earlier entries\n".repeat(90) +
                "    public static int cents(int sku) { return sku * 100; }\n" +
                "    public static int deliveryFee(int sku) { return 50; }\n}"
        complete(
            source =
                """
                class Checkout {
                    int clamp(int value) { return value; }
                    int total(int sku) {
                        return clamp(PriceBook.cents(sku) + <caret>);
                    }
                }
                """
                    .trimIndent(),
            files = mapOf("PriceBook.java" to prices),
            answer = { prompt ->
                val method =
                    Regex("""int (\w+Fee)\(int sku\)""")
                        .find(prompt.extraFiles.singleOrNull()?.content.orEmpty())
                        ?.groupValues
                        ?.get(1)
                "PriceBook.$method(sku));"
            },
            insertion = "PriceBook.deliveryFee(sku)",
            resolve = "deliveryFee" to "PriceBook.java",
        ) { prompt ->
            val pricesSlice = prompt.extraFiles.single()
            assertEquals("PriceBook.java", pricesSlice.path)
            assertTrue("int cents(int sku)" in pricesSlice.content)
            assertFalse("class PriceBook" in pricesSlice.content)
            assertTrue(prompt.suffix.startsWith(");"))
        }
    }

    fun testImportOutsideImmediateCaretWindow() {
        val source =
            "import rates.Unused;\nimport rates.Discount;\nimport rates.PrivateRates;\n" +
                "class Checkout {\n    int total(Discount rules, PrivateRates rates, int amount) {\n" +
                "        // apply regional discounts\n".repeat(10) +
                "        return <caret>;\n    }\n}"
        complete(
            source,
            files =
                mapOf(
                    "rates/Discount.java" to
                        "package rates; public interface Discount { int net(int amount); }",
                    "rates/Unused.java" to "package rates; public class Unused {}",
                    "rates/PrivateRates.java" to "package rates; public class PrivateRates {}",
                ),
            answer = { "rules.net(amount);" },
            insertion = "rules.net(amount)",
            resolve = "net" to "Discount.java",
        ) { prompt ->
            assertEquals(listOf("Discount.java"), prompt.extraFiles.map { it.path })
            assertTrue("int net(int amount)" in prompt.extraFiles.single().content)
        }
    }

    fun testTypingResolvesReceiverTypeDeclaredBeyondPromptWindow() {
        val source =
            "class Checkout {\n    private Basket basket;\n" +
                "    // other fields and helpers\n".repeat(110) +
                "    int total() {\n        return basket.s<caret>;\n    }\n}"
        complete(
            source,
            files = mapOf("Basket.java" to "interface Basket { int subtotalInCents(); }"),
            automatic = true,
            answer = { "ubtotalInCents()<|file_sep|>Other.java\nclass Other {}" },
            insertion = "ubtotalInCents()",
            resolve = "subtotalInCents" to "Basket.java",
        ) { prompt ->
            assertFalse("Basket" in prompt.prefix)
            assertTrue(
                prompt.extraFiles.any {
                    it.path == "Basket.java" && "subtotalInCents" in it.content
                },
            )
        }
    }

    fun testPartialMemberNameFindsDistantMethodOnGenericReturnType() {
        val source =
            "class Checkout {\n    Basket<String> cart() { return null; }\n" +
                "    // other helpers\n".repeat(165) +
                "    int total() { return cart().subt<caret>; }\n}"
        val type =
            "interface Basket<T> {\n" +
                (1..72).joinToString("") { "    int unrelatedMethod$it(T item);\n" } +
                "    int subtotalInCents();\n}"
        complete(
            source,
            files = mapOf("Basket.java" to type),
            answer = { prompt ->
                if (prompt.extraFiles.any { "int subtotalInCents();" in it.content })
                    "otalInCents()"
                else "ract()"
            },
            insertion = "otalInCents()",
            resolve = "subtotalInCents" to "Basket.java",
        ) { prompt ->
            assertFalse("Basket" in prompt.prefix)
            val excerpt = prompt.extraFiles.single { it.path == "Basket.java" }.content
            assertFalse("interface Basket" in excerpt)
            assertTrue("int subtotalInCents();" in excerpt)
        }
    }

    fun testReferencesAfterTheCaretIdentifyTheMissingOperand() {
        complete(
            source = "class Checkout { int total() { return <caret> + Prices.tax(); } }",
            files =
                mapOf(
                    "Prices.java" to
                        "class Prices { static int tax() { return 7; } static int net() { return 42; } }",
                ),
            answer = { "Prices.net()" },
            insertion = "Prices.net()",
            resolve = "net" to "Prices.java",
        ) { prompt ->
            assertEquals("Prices.java", prompt.extraFiles.single().path)
            assertTrue("int net()" in prompt.extraFiles.single().content)
        }
    }

    fun testSameFileMemberBeyondSuffixUsesOneDeclarationLine() {
        val source =
            "class Checkout {\n    int total(Basket cart) { return cart.subt<caret>(); }\n" +
                "    // other helpers\n".repeat(165) +
                "    interface Basket {\n        int unrelated();\n        int subtotalInCents();\n    }\n}"
        complete(
            source,
            answer = { prompt ->
                if (prompt.extraFiles.singleOrNull()?.content == "int subtotalInCents();")
                    "subtotalInCents();"
                else "subtract()"
            },
            insertion = "otalInCents",
            resolve = "subtotalInCents" to "Checkout.java",
        ) { prompt ->
            assertFalse("subtotalInCents" in prompt.suffix)
            assertEquals("Checkout.java", prompt.extraFiles.single().path)
            assertEquals("int subtotalInCents();", prompt.extraFiles.single().content)
        }
    }

    fun testEnclosingDeclarationsAndMultilineBlock() {
        val source =
            "class Checkout {\n    int capped(int amount, int limit) {\n" +
                "        // earlier steps in this calculation\n".repeat(90) +
                "        <caret>\n        return amount;\n    }\n}"
        val block = "if (amount > limit) {\n            return limit;\n        }"
        complete(
            source,
            answer = { "$block\n        return amount;\n    }\n}" },
            insertion = block,
        ) { prompt ->
            assertFalse("int capped" in prompt.prefix)
            assertEquals("Checkout.java", prompt.filePath)
            val outer = prompt.extraFiles.single()
            assertEquals("Checkout.java", outer.path)
            assertEquals("class Checkout {\nint capped(int amount, int limit) {", outer.content)
        }
    }

    fun testRelatedSourcesRequireOptInEvenWhenResolved() {
        complete(
            source = "class Checkout { int total() { return PriceBook.cents() + <caret>; } }",
            files =
                mapOf("PriceBook.java" to "class PriceBook { static int cents() { return 99; } }"),
            related = false,
            answer = { "1;" },
            insertion = "1",
            resolve = "cents" to "PriceBook.java",
        ) { prompt ->
            assertTrue(prompt.extraFiles.isEmpty())
        }
    }

    private fun complete(
        source: String,
        files: Map<String, String> = emptyMap(),
        related: Boolean = true,
        automatic: Boolean = false,
        answer: (FimContext) -> String,
        insertion: String,
        resolve: Pair<String, String>? = null,
        verify: (FimContext) -> Unit,
    ) {
        val preferences =
            InlinePreferences(
                automatic = automatic,
                relatedFiles = related,
                exclusions = "PrivateRates.java",
            )
        withEditorModel(preferences, inputTokens = 1024, answer = answer) { requests ->
            runInEdtAndWait {
                for ((name, text) in files) {
                    val file = myFixture.addFileToProject(name, text)
                    assertFalse(FileEditorManager.getInstance(project).isFileOpen(file.virtualFile))
                }
                val prefix = source.substringBefore("<caret>")
                val initial =
                    if (automatic) source.removeRange(prefix.lastIndex, prefix.length) else source
                myFixture.configureByText("Checkout.java", initial)
                assertEquals("JAVA", myFixture.file.language.id)
                if (automatic) myFixture.type(prefix.last())
                PsiDocumentManager.getInstance(project).commitAllDocuments()
                if (!automatic)
                    myFixture.performEditorAction(IdeActions.ACTION_CALL_INLINE_COMPLETION)
                fun ghost() = InlineCompletionContext.getOrNull(myFixture.editor)?.textToInsert()
                PlatformTestUtil.waitWithEventsDispatching(
                    "Missing Java suggestion",
                    { !ghost().isNullOrEmpty() },
                    30,
                )
                val prompt = requests.single()
                assertEquals(FimSchema.QWEN, prompt.schema)
                assertTrue(prefix.endsWith(prompt.prefix))
                val suffix = source.substringAfter("<caret>")
                if (suffix.length <= 512) assertEquals(suffix, prompt.suffix)
                else assertTrue(prompt.suffix.length >= 512 && suffix.startsWith(prompt.suffix))
                verify(prompt)
                assertEquals(insertion, ghost())
            }
            myFixture.testInlineCompletion { insertWithTab() }
            runInEdtAndWait {
                myFixture.checkResult(source.replace("<caret>", "$insertion<caret>"))
                PsiDocumentManager.getInstance(project).commitAllDocuments()
                assertNull(PsiTreeUtil.findChildOfType(myFixture.file, PsiErrorElement::class.java))
                if (resolve != null) {
                    val offset =
                        myFixture.file.text.lastIndexOf(
                            resolve.first,
                            myFixture.editor.caretModel.offset,
                        )
                    val target = myFixture.file.findReferenceAt(offset)?.resolve()
                    assertEquals(resolve.second, target?.containingFile?.name)
                }
            }
        }
    }
}
