package de.moritzf.quota.idea.completion

import de.moritzf.proxy.fim.FimContext
import de.moritzf.proxy.fim.FimSchema
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelatedSymbolsTest {
    private val symbols =
        RelatedSymbols(
            FimContext(
                FimSchema.UNKNOWN_CHAT,
                "import app.OldType\nval old: OldType\n" +
                    " ".repeat(300) +
                    "class Checkout { fun total(cart: Basket) = ",
                "\n}\nval tax: TaxRate",
            ),
        )

    @Test
    fun favorsExactNearbyNamesAndSharedSymbolsOverIncidentalMatches() {
        val previous = symbols.score("OldType", "class OldType")
        assertTrue(previous > 0)
        assertTrue(symbols.score("Basket", "class Basket") > previous)
        assertTrue(symbols.score("Rates", "fun charge(cart: Basket): TaxRate") > 0)
        assertTrue(symbols.mentions("TaxRate"))
        assertFalse(symbols.mentions("Check"))
        assertEquals(0, symbols.score("Unrelated", "val cart = cart + cart"))
        assertEquals(0, symbols.score("Unrelated", "class Account { fun login() = true }"))
    }

    @Test
    fun unusedImportsDoNotSelectClosedOrOpenFiles() {
        val head = "import rates.Unused;\nimport rates.TaxRate;\nimport static rates.Money.round;\n"
        val prefix = head + "TaxRate tax;\nreturn round(tax."
        val symbols = RelatedSymbols(FimContext(FimSchema.QWEN, prefix, ""))
        val offsets = symbols.referenceOffsets(prefix.length, head)
        assertEquals(0, symbols.score("Unused", "class Unused {}"))
        assertFalse(offsets.any { it < head.indexOf('\n') })
        assertTrue(head.indexOf("TaxRate;") + "TaxRate".lastIndex in offsets)
        assertTrue(head.indexOf("round;") + "round".lastIndex in offsets)
    }

    @Test
    fun receiverOffsetsReferToTheOriginalDocument() {
        for (prefix in
            listOf("return cart.", "return cart?.sub", "this.cart.sub", "return cart().sub")) {
            val symbols = RelatedSymbols(FimContext(FimSchema.QWEN, prefix, ""))
            assertEquals(
                9000 + prefix.indexOf("cart"),
                symbols.receiverOffset(9000 + prefix.length),
            )
            assertEquals(prefix.substringAfterLast('.'), symbols.memberPrefix)
        }
    }

    @Test
    fun usesOnlyTheRestOfTheCurrentLineForSuffixReferences() {
        val suffix = " + Prices.tax(sku);\nOther.unrelated();"
        val symbols = RelatedSymbols(FimContext(FimSchema.QWEN, "return ", suffix))
        assertEquals(
            listOf("Prices", "tax", "sku").map { 500 + suffix.indexOf(it) },
            symbols.referenceOffsets(500, "").toList(),
        )
    }
}
