package com.revanthmukka.pricetrack.domain.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemUnderstandingTest {
  private val milk = ItemInputs("1111111", "costco", "Costco", listOf("KS ORG WH MK"))
  private val water = ItemInputs("2222222", "costco", "Costco", listOf("KSWTR40PK"), unitPriceCents = 499)
  private val kimchi = ItemInputs("3333333", "costco", "Costco", listOf("KIMCHI"), siteName = "Sample Sliced Napa Cabbage Kimchi, 52.9 oz")

  @Test fun prompt_lists_items_categories_and_corrections() {
    val p = ItemUnderstanding.prompt(listOf(milk, water), listOf(Correction("SAMPLE SOAP", "Household")))
    assertTrue(p.contains("\"id\":\"1111111\""))
    assertTrue(p.contains("KS ORG WH MK"))
    assertTrue(p.contains("Dairy & Eggs"))
    assertTrue(p.contains("\"SAMPLE SOAP\" is Household"))
    assertTrue(p.contains("\"price\":\"$4.99\""))
    assertFalse(p.contains("Allowed categories: Gas"))
  }

  @Test fun parses_fenced_json_and_validates() {
    val reply =
      """
      ```json
      [{"id":"1111111","name":"Kirkland Signature Organic Whole Milk","category":"dairy & eggs","subcategory":"Milk","confidence":0.92},
       {"id":"2222222","name":"Kirkland Signature Water 40 pack","category":"Beverages","subcategory":"Water","confidence":0.88},
       {"id":"9999999","name":"Stranger","category":"Pantry","confidence":0.9},
       {"id":"3333333","name":"Napa Cabbage Kimchi","category":"Spaceships","confidence":0.7}]
      ```
      """.trimIndent()
    val out = ItemUnderstanding.parse(reply, listOf(milk, water, kimchi))!!
    assertEquals(setOf("1111111", "2222222", "3333333"), out.keys)
    assertEquals(Understanding("Kirkland Signature Organic Whole Milk", "Dairy & Eggs", "Milk", 0.92), out["1111111"])
    assertEquals("Beverages", out.getValue("2222222").category)
    // A category outside the list is unknown, with no confidence.
    assertEquals("", out.getValue("3333333").category)
    assertEquals(0.0, out.getValue("3333333").confidence, 0.0)
  }

  @Test fun no_json_array_means_retry() {
    assertNull(ItemUnderstanding.parse("Sorry, I can't help with that.", listOf(milk)))
    assertNull(ItemUnderstanding.parse("[not json", listOf(milk)))
  }

  @Test fun invented_words_drop_the_name_but_keep_the_category() {
    val reply = """[{"id":"1111111","name":"Horizon Organic Whole Milk Vanilla","category":"Dairy & Eggs","subcategory":"Milk","confidence":0.9}]"""
    val u = ItemUnderstanding.parse(reply, listOf(milk))!!.getValue("1111111")
    assertEquals("", u.name)
    assertEquals("Dairy & Eggs", u.category)
    assertTrue(ItemUnderstanding.grounded("Napa Cabbage Kimchi 52.9 oz", kimchi))
    assertFalse(ItemUnderstanding.grounded("Spicy Pork Kimchi", kimchi))
  }

  @Test fun a_confident_decoder_disagreeing_sends_the_item_to_review() {
    val model = Understanding("Organic Whole Milk", "Pantry", "Milk", 0.9)
    val decoded = DecodedName("Kirkland Signature Organic Whole Milk", "Dairy & Eggs", 0.9)
    assertTrue(ItemUnderstanding.reconcile(model, decoded).confidence < ItemUnderstanding.MIN_CONFIDENCE)
    val agree = model.copy(category = "Dairy & Eggs")
    assertEquals(agree, ItemUnderstanding.reconcile(agree, decoded))
  }

  @Test fun corrections_carry_to_similar_names_only() {
    val corrected = listOf("Sample Sparkling Lime Water 24 pack" to "Beverages", "Sample Dish Soap" to "Household")
    assertEquals("Beverages", ItemUnderstanding.similarCorrection("Sample Sparkling Lime Water 35 pack", corrected))
    assertNull(ItemUnderstanding.similarCorrection("Sample Lime Tortilla Chips", corrected))
    assertNull(ItemUnderstanding.similarCorrection("Water", corrected))
  }

  @Test fun input_hash_changes_with_new_inputs_only() {
    val a = ItemUnderstanding.inputHash(kimchi)
    assertEquals(a, ItemUnderstanding.inputHash(kimchi.copy(unitPriceCents = 1)))
    assertNotEquals(a, ItemUnderstanding.inputHash(kimchi.copy(breadcrumb = "Grocery > Deli")))
  }
}
