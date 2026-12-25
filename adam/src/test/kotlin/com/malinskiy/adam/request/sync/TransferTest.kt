package com.malinskiy.adam.request.sync

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.malinskiy.adam.Const
import com.malinskiy.adam.request.sync.model.FileEntryV1
import com.malinskiy.adam.server.junit4.AdbServerRule
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.time.Instant

class TransferTest {
    @get:Rule val adb = AdbServerRule()

    @get:Rule val temp = TemporaryFolder()

    @Test
    fun testPullFileToMissingDestination() = runBlocking {
        val destination = temp.root.resolve("subdir/file")
        adb.server.multipleSessions {
            var stat = true
            other("sync:") {
                respondOkay()
                if (stat) {
                    stat = false
                    expectStat { "/file" }
                    respondStat(3, Const.FileType.S_IFREG.toInt())
                } else {
                    expectRecv { "/file" }
                    output.respondData("abc".toByteArray())
                    output.respondDoneDone()
                }
            }
        }
        assertThat(adb.client.execute(PullRequest("/file", destination, emptyList()))).isEqualTo(true)
        assertThat(destination.readText()).isEqualTo("abc")
    }

    @Test
    fun testPullCreatesEmptyDirectory() = runBlocking {
        adb.server.multipleSessions {
            var stat = true
            other("sync:") {
                respondOkay()
                if (stat) {
                    stat = false
                    expectStat { "/empty" }
                    respondStat(0, Const.FileType.S_IFDIR.toInt())
                } else {
                    expectList { "/empty" }
                    output.respondDone()
                }
            }
        }
        assertThat(adb.client.execute(PullRequest("/empty", temp.root, emptyList()))).isEqualTo(true)
        assertThat(temp.root.resolve("empty").isDirectory).isEqualTo(true)
    }

    @Test
    fun testPushEmptyDirectoryUsesOneMkdir() = runBlocking {
        adb.server.multipleSessions {
            other("sync:") {
                respondOkay()
                expectStat { "/target dir" }
                respondStat(0)
            }
            other("shell:mkdir -p '/target dir';echo x$?") {
                respondOkay()
                respondShellV1("x0")
            }
        }
        assertThat(adb.client.execute(PushRequest(temp.root, "/target dir", emptyList()))).isEqualTo(true)
    }

    @Test
    fun testFileTypesDoNotOverlap() {
        val link = FileEntryV1(mode = Const.FileType.S_IFLNK or 511u, size = 0u, mtime = Instant.fromEpochSeconds(0))
        assertThat(link.isLink()).isEqualTo(true)
        assertThat(link.isRegularFile()).isEqualTo(false)
        assertThat(link.copy(mode = Const.FileType.S_IFBLK).isDirectory()).isEqualTo(false)
    }
}
