package app.droidpilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class WebSearchClientTest {
    @Test
    fun detectsCurrentInformationRequestsForAutomaticSearch() {
        assertTrue(WebSearchClient.shouldSearchAutomatically("Какая сейчас цена биткоина?"))
        assertTrue(WebSearchClient.shouldSearchAutomatically("Найди в интернете последние новости"))
        assertTrue(!WebSearchClient.shouldSearchAutomatically("Объясни, что такое рекурсия"))
        assertTrue(!WebSearchClient.shouldSearchAutomatically("Расскажи о сценарии фильма"))
    }

    @Test
    fun parsesSearchResultsWithTitleUrlAndSnippet() {
        val html = """
            <div class="result">
              <a class="result__a" href="https://example.com/article">Fresh result</a>
              <a class="result__snippet">A current fact from the page.</a>
            </div>
        """.trimIndent()
        val results = WebSearchClient.parseResults(html)
        assertEquals(1, results.size)
        assertEquals("Fresh result", results[0].title)
        assertEquals("https://example.com/article", results[0].url)
        assertEquals("A current fact from the page.", results[0].snippet)
    }

    @Test
    fun rejectsPrivateResolvedAddresses() {
        assertTrue(!WebSearchClient.isPublicAddress(InetAddress.getByName("127.0.0.1")))
        assertTrue(!WebSearchClient.isPublicAddress(InetAddress.getByName("192.168.1.1")))
        assertTrue(WebSearchClient.isPublicAddress(InetAddress.getByName("8.8.8.8")))
    }

    @Test
    fun rejectsLocalAndNonHttpTargets() {
        assertTrue(!WebSearchClient.isSafePublicUrl("http://127.0.0.1/admin"))
        assertTrue(!WebSearchClient.isSafePublicUrl("http://localhost/"))
        assertTrue(!WebSearchClient.isSafePublicUrl("file:///etc/passwd"))
        assertTrue(!WebSearchClient.isSafePublicUrl("https://192.168.1.1/"))
        assertTrue(WebSearchClient.isSafePublicUrl("https://example.com/article"))
    }

    @Test
    fun allowsPublicHostnamesWithHexLookingPrefixesAndBlocksIpv6Loopback() {
        assertTrue(WebSearchClient.isSafePublicUrl("https://fcdn.example.com/article"))
        assertTrue(WebSearchClient.isSafePublicUrl("https://fd.example.org/"))
        assertTrue(!WebSearchClient.isSafePublicUrl("https://[::1]/admin"))
        assertTrue(!WebSearchClient.isSafePublicUrl("https://[fd00::1]/"))
        assertTrue(WebSearchClient.isSafePublicUrl("https://10.example.com/"))
    }
}
