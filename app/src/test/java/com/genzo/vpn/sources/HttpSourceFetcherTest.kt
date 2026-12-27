package com.genzo.vpn.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpSourceFetcherTest {
    private val fetcher = HttpSourceFetcher()

    @Test
    fun selectsProxyDocumentsButNotRoutingListsFromLargeRepository() {
        val proxyFiles = listOf(
            "BLACK_SS+All_RUS.txt",
            "BLACK_SS_WEAK_DPI_RUS.txt",
            "BLACK_VLESS_RUS.txt",
            "BLACK_VLESS_RUS_mobile.txt",
        )
        val routingFiles = listOf(
            "Vless-Reality-White-Lists-Rus-Mobile.txt",
            "WHITE-CIDR-RU-all.txt",
            "WHITE-SNI-RU-all.txt",
        )
        val exportFiles = (1..60).map { "exports/profile-$it.txt" }

        val selected = fetcher.selectRepositoryPaths(proxyFiles + routingFiles + exportFiles)

        assertEquals(proxyFiles, selected)
        assertTrue(selected.none { fetcher.isRoutingListPath(it) })
    }

    @Test
    fun fallsBackToAvailableDocumentsWhenRootProxyNamesAreUnknown() {
        val nestedFiles = (1..60).map { "nested/document-$it.conf" }
        val selected = fetcher.selectRepositoryPaths(nestedFiles)

        assertEquals(50, selected.size)
        assertFalse(selected.any { fetcher.isRoutingListPath(it) })
    }

    @Test
    fun recognizesWhitelistAndRoutingListNames() {
        assertTrue(fetcher.isRoutingListPath("profiles/white_lists.txt"))
        assertTrue(fetcher.isRoutingListPath("rules/domain-route.txt"))
        assertFalse(fetcher.isRoutingListPath("BLACK_VLESS_RUS.txt"))
    }
}
