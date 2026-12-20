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
                "import app.OldType\n" +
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
}
