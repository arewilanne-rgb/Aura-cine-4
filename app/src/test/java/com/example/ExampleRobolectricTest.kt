package com.example

import com.example.browser.AuraBridge
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val candidates = listOf(
      File("src/main/res/values/strings.xml"),
      File("app/src/main/res/values/strings.xml")
    )
    val stringsFile = candidates.firstOrNull { it.exists() }
      ?: error("strings.xml introuvable")
    val xml = stringsFile.readText()
    val match = Regex("""<string\s+name="app_name">([^<]+)</string>""").find(xml)
    assertEquals("Aura Ciné", match?.groupValues?.get(1))
    assertTrue(AuraBridge.isPublicHostName("cdn.example.com"))
    assertFalse(AuraBridge.isPublicHostName("127.0.0.1"))
    assertFalse(AuraBridge.isPublicHostName("localhost"))
  }
}
