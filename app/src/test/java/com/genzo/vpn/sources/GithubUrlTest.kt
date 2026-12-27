package com.genzo.vpn.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubUrlTest {
    @Test
    fun parsesRepositoryAndCanonicalizesUrl() {
        val target = GithubUrl.parse("https://github.com/owner/project.git/")
        assertTrue(target.isRepository)
        assertEquals("owner", target.owner)
        assertEquals("project", target.repository)
        assertEquals("https://github.com/owner/project", target.url)
    }

    @Test
    fun parsesBlobAndRawFiles() {
        val blob = GithubUrl.parse("https://github.com/owner/project/blob/main/configs/servers.txt")
        assertEquals("main", blob.ref)
        assertEquals("configs/servers.txt", blob.path)
        assertEquals(
            "https://raw.githubusercontent.com/owner/project/main/configs/servers.txt",
            blob.rawUrl(),
        )
        val raw = GithubUrl.parse("https://raw.githubusercontent.com/owner/project/dev/servers.txt")
        assertEquals("dev", raw.ref)
        assertEquals("servers.txt", raw.path)
    }

    @Test
    fun parsesFullyQualifiedRawRefs() {
        val target = GithubUrl.parse(
            "https://raw.githubusercontent.com/owner/project/refs/heads/main/configs/servers.txt",
        )
        assertEquals("main", target.ref)
        assertEquals("configs/servers.txt", target.path)
        assertEquals(
            "https://raw.githubusercontent.com/owner/project/main/configs/servers.txt",
            target.rawUrl(),
        )
    }

    @Test
    fun preservesPlusInRawFileNames() {
        val target = GithubUrl.parse(
            "https://raw.githubusercontent.com/owner/project/main/BLACK_SS+All_RUS.txt",
        )
        assertEquals(
            "https://raw.githubusercontent.com/owner/project/main/BLACK_SS%2BAll_RUS.txt",
            target.rawUrl(),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonGithubHost() {
        GithubUrl.parse("https://example.com/owner/project")
    }

    @Test
    fun encodesSpacesInRawPath() {
        val target = GithubUrl.parse("https://github.com/owner/project/blob/main/my%20servers.txt")
        assertEquals(
            "https://raw.githubusercontent.com/owner/project/main/my%20servers.txt",
            target.rawUrl(),
        )
    }
}
