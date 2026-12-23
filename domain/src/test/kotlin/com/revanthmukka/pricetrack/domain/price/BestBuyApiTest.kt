package com.revanthmukka.pricetrack.domain.price

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BestBuyApiTest {
  @Test
  fun `sku url encodes the key`() {
    assertEquals(
      "https://api.bestbuy.com/v1/products/6447382.json?show=sku,name,salePrice,regularPrice,onSale,url,upc&apiKey=abc123",
      BestBuyApi.skuUrl("6447382", "abc123"),
    )
    assertEquals(
      "https://api.bestbuy.com/v1/products/6447382.json?show=sku,name,salePrice,regularPrice,onSale,url,upc&apiKey=a%2Bb%26c%3Dd%20e",
      BestBuyApi.skuUrl(" 6447382 ", "a+b&c=d e"),
    )
  }

  @Test
  fun `upc url`() {
    assertEquals(
      "https://api.bestbuy.com/v1/products(upc=012345678905)?format=json&show=sku,name,salePrice,regularPrice,onSale,url,upc&apiKey=k%2F1",
      BestBuyApi.upcUrl("012345678905", "k/1"),
    )
  }

  @Test
  fun `invalid ids give empty urls`() {
    for (bad in listOf("", " ", "64473a2", "6447382;drop", "123.45", "-1", "1".repeat(20), "6447382)&apiKey=x")) {
      assertEquals(bad, "", BestBuyApi.skuUrl(bad, "key"))
      assertEquals(bad, "", BestBuyApi.upcUrl(bad, "key"))
    }
  }

  @Test
  fun `parses a single product`() {
    val json =
      """{"sku":6447382,"name":"Sample - Wireless Earbuds","salePrice":189.99,"regularPrice":249.99,"onSale":true,
        "url":"https://api.bestbuy.com/click/-/6447382/pdp","upc":"012345678905"}"""
    assertEquals(
      listOf(BestBuyProduct("6447382", "Sample - Wireless Earbuds", 18999, 24999, "https://api.bestbuy.com/click/-/6447382/pdp", "012345678905", true)),
      BestBuyApi.parse(json),
    )
  }

  @Test
  fun `parses a products list`() {
    val json =
      """{"from":1,"to":2,"total":2,"products":[
        {"sku":6500001,"name":"Sample Monitor","salePrice":299.99,"regularPrice":299.99,"onSale":false,"url":"","upc":"000000000001"},
        {"sku":"6500002","name":"Sample Cable","salePrice":9.9,"regularPrice":12,"onSale":"true"},
        {"name":"no sku, skipped"}]}"""
    val products = BestBuyApi.parse(json)
    assertEquals(listOf("6500001", "6500002"), products.map { it.sku })
    assertEquals(29999L, products[0].salePriceCents)
    assertEquals(false, products[0].onSale)
    assertEquals(990L, products[1].salePriceCents)
    assertEquals(1200L, products[1].regularPriceCents)
    assertEquals(true, products[1].onSale)
  }

  @Test
  fun `bad json gives an empty list`() {
    for (bad in listOf("", "null", "{", "[1,2", "<html>", "{\"products\":42}", "\"text\"")) {
      assertTrue(bad, BestBuyApi.parse(bad).isEmpty())
    }
  }
}
